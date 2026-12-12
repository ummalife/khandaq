package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NAMES.md §12.1): every vector of tools/names/name_vectors.json against the Android port, as
 * name_vectors_check.py checks the reference: own and username verdicts (with the ru and en texts of the app's
 * resources), incoming names, fallback labels, handles, display texts and incoming handles, plus the properties
 * every client relies on (cleaning is idempotent, a cleaned name passes validation, a valid name arrives unchanged).
 *
 * <p>The vectors are a copy in the test resources; {@link #the_copy_is_the_contract_file} keeps it byte for byte the
 * file of tools/names/.
 */
public class NameRulesVectorsTest
{
    private static final String RESOURCE = "names/name_vectors.json";

    @Test
    public void the_copy_is_the_contract_file() throws Exception
    {
        final byte[] copy = resourceBytes();
        final byte[] contract = Files.readAllBytes(repoFile("tools/names/name_vectors.json").toPath());
        assertEquals("src/test/resources/" + RESOURCE + " differs from tools/names/name_vectors.json: copy it again",
                     sha256(contract), sha256(copy));
    }

    @Test
    public void every_vector_passes() throws Exception
    {
        final JsonObject doc = JsonParser.parseString(new String(resourceBytes(), StandardCharsets.UTF_8))
                                         .getAsJsonObject();
        assertEquals(NameRules.CONTRACT_VERSION, doc.get("contract_version").getAsInt());
        assertEquals(NameCharClasses.UNICODE_VERSION, doc.get("unicode_version").getAsString());
        final JsonObject limits = doc.getAsJsonObject("limits");
        assertEquals(NameRules.MAX_CODE_POINTS, limits.get("max_code_points").getAsInt());
        assertEquals(NameRules.MAX_UTF8_BYTES, limits.get("max_utf8_bytes").getAsInt());
        assertEquals(NameRules.MAX_MARKS_PER_LETTER, limits.get("max_marks_per_letter").getAsInt());

        final String key = doc.get("fallback_public_key").getAsString();
        final NameRulesText.Templates en = templates("values");
        final NameRulesText.Templates ru = templates("values-ru");
        final List<String> failures = new ArrayList<>();
        int total = 0;

        for (final JsonElement e : doc.getAsJsonArray("cases"))
        {
            total++;
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final byte[] bytes = c.has("input_hex") ? unhex(c.get("input_hex").getAsString()) : null;
            final String text = bytes != null ? null : input(c);

            if (c.has("own"))
            {
                checkVerdict(id, "own", NameRules.validateOwnName(text, NameRules.Kind.DISPLAY),
                             c.getAsJsonObject("own"), en, ru, failures);
            }
            if (c.has("username"))
            {
                checkVerdict(id, "username", NameRules.validateOwnName(text, NameRules.Kind.USERNAME),
                             c.getAsJsonObject("username"), en, ru, failures);
            }

            final JsonObject inc = c.getAsJsonObject("incoming");
            final String cleaned = bytes != null ? NameRules.sanitizeIncomingName(bytes)
                                                 : NameRules.sanitizeIncomingName(text);
            expect(failures, id + ": incoming", inc.get("name").getAsString(), cleaned);
            expect(failures, id + ": incoming.fallback", inc.get("fallback").getAsBoolean(), cleaned.isEmpty());
            if (inc.has("display_en"))
            {
                final String shown = bytes != null ? NameRules.displayName(NameRules.decodeWire(bytes), key,
                                                                           en.get(R.string.name_fallback_member))
                                                   : NameRules.displayName(text, key,
                                                                           en.get(R.string.name_fallback_member));
                expect(failures, id + ": display_en", inc.get("display_en").getAsString(), shown);
            }
            if (inc.has("display_ru"))
            {
                final String shown = bytes != null ? NameRules.displayName(NameRules.decodeWire(bytes), key,
                                                                           ru.get(R.string.name_fallback_member))
                                                   : NameRules.displayName(text, key,
                                                                           ru.get(R.string.name_fallback_member));
                expect(failures, id + ": display_ru", inc.get("display_ru").getAsString(), shown);
            }
            if (inc.has("handle"))
            {
                expect(failures, id + ": handle", inc.get("handle").getAsString(),
                       NameRules.mentionHandle(cleaned, key));
            }
            // The properties every client relies on.
            expect(failures, id + ": idempotent", cleaned, NameRules.sanitizeIncomingName(cleaned));
            if (!cleaned.isEmpty())
            {
                final NameRules.Verdict again = NameRules.validateOwnName(cleaned, NameRules.Kind.DISPLAY);
                if (!again.valid)
                {
                    failures.add(id + ": cleaned name " + cleaned + " fails validation (" + again.code + ")");
                }
            }
            if (text != null)
            {
                final NameRules.Verdict own = NameRules.validateOwnName(text, NameRules.Kind.DISPLAY);
                if (own.valid)
                {
                    expect(failures, id + ": a valid name changes when received", own.normalized, cleaned);
                }
            }
        }

        for (final JsonElement e : doc.getAsJsonArray("display_text_cases"))
        {
            total++;
            final JsonObject c = e.getAsJsonObject();
            final String got = c.has("input_hex") ? NameRules.sanitizeDisplayText(unhex(c.get("input_hex").getAsString()))
                                                  : NameRules.sanitizeDisplayText(input(c));
            expect(failures, c.get("id").getAsString() + ": display text", c.get("display").getAsString(), got);
        }

        // KHANDAQ (12.12.2026, docs/NAMES.md section 8): the name a file's entry shows; "" where the word File stands.
        for (final JsonElement e : doc.getAsJsonArray("file_name_cases"))
        {
            total++;
            final JsonObject c = e.getAsJsonObject();
            final String got = c.has("input_hex") ? NameRules.shownFileName(unhex(c.get("input_hex").getAsString()))
                                                  : NameRules.shownFileName(input(c));
            expect(failures, c.get("id").getAsString() + ": shown file name", c.get("shows").getAsString(), got);
        }

        for (final JsonElement e : doc.getAsJsonArray("handle_cases"))
        {
            total++;
            final JsonObject c = e.getAsJsonObject();
            final JsonElement want = c.get("result");
            expect(failures, c.get("id").getAsString() + ": incoming_handle",
                   want.isJsonNull() ? null : want.getAsString(),
                   NameRules.incomingHandle(c.get("handle").getAsString()));
        }

        for (final JsonElement e : doc.getAsJsonArray("shared_name_cases"))
        {
            total++;
            final JsonObject c = e.getAsJsonObject();
            final String one = c.getAsJsonArray("names").get(0).getAsString();
            final String other = c.getAsJsonArray("names").get(1).getAsString();
            expect(failures, c.get("id").getAsString() + ": one key", c.get("same").getAsBoolean(),
                   NameRules.sharedNameKey(one).equals(NameRules.sharedNameKey(other)));
        }

        assertEquals(331, total);
        assertTrue(failures.size() + " of " + total + " vectors fail:\n" + String.join("\n", failures),
                   failures.isEmpty());
        System.out.println("NameRulesVectorsTest: " + total + " vectors, 0 failures");
    }

    private static void checkVerdict(final String id, final String what, final NameRules.Verdict got,
                                     final JsonObject want, final NameRulesText.Templates en,
                                     final NameRulesText.Templates ru, final List<String> failures)
    {
        final String at = id + ": " + what;
        expect(failures, at + ".valid", want.get("valid").getAsBoolean(), got.valid);
        expect(failures, at + ".code", want.get("code").isJsonNull() ? null : want.get("code").getAsString(),
               got.code);
        if (want.has("normalized"))
        {
            expect(failures, at + ".normalized",
                   want.get("normalized").isJsonNull() ? null : want.get("normalized").getAsString(), got.normalized);
        }
        if (want.has("params"))
        {
            final Map<String, Object> params = new HashMap<>();
            for (final Map.Entry<String, JsonElement> p : want.getAsJsonObject("params").entrySet())
            {
                final JsonElement v = p.getValue();
                params.put(p.getKey(), v.getAsJsonPrimitive().isNumber() ? (Object) v.getAsInt() : v.getAsString());
            }
            expect(failures, at + ".params", params, new HashMap<>(got.params));
        }
        if (want.has("message_en"))
        {
            expect(failures, at + ".message_en", want.get("message_en").getAsString(),
                   NameRulesText.message(en, got, Locale.ENGLISH));
        }
        if (want.has("message_ru"))
        {
            expect(failures, at + ".message_ru", want.get("message_ru").getAsString(),
                   NameRulesText.message(ru, got, new Locale("ru")));
        }
    }

    private static void expect(final List<String> failures, final String what, final Object want, final Object got)
    {
        if (want == null ? got != null : !want.equals(got))
        {
            failures.add(what + " = " + got + ", want " + want);
        }
    }

    /** input, or input_utf16: code units, a lone surrogate included. */
    private static String input(final JsonObject c)
    {
        if (c.has("input_utf16"))
        {
            final JsonArray units = c.getAsJsonArray("input_utf16");
            final StringBuilder sb = new StringBuilder();
            for (final JsonElement u : units)
            {
                sb.append((char) u.getAsInt());
            }
            return sb.toString();
        }
        return c.get("input").getAsString();
    }

    static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static byte[] resourceBytes() throws IOException
    {
        try (InputStream in = NameRulesVectorsTest.class.getClassLoader().getResourceAsStream(RESOURCE))
        {
            assertNotNull(RESOURCE + " is not among the test resources", in);
            final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            final byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0)
            {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    static String sha256(final byte[] data) throws Exception
    {
        final byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        final StringBuilder sb = new StringBuilder();
        for (final byte b : d)
        {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    /** A file of the repository; Gradle runs unit tests from the module directory, an IDE maybe from elsewhere. */
    static File repoFile(final String relative)
    {
        File dir = new File("").getAbsoluteFile();
        while (dir != null)
        {
            final File f = new File(dir, relative);
            if (f.isFile())
            {
                return f;
            }
            dir = dir.getParentFile();
        }
        throw new AssertionError(relative + " not found from " + new File("").getAbsolutePath());
    }

    /** The app's words of one values folder by resource id, as Context.getString gives them. */
    static NameRulesText.Templates templates(final String folder) throws Exception
    {
        final Map<String, String> byName = new HashMap<>();
        final Pattern string = Pattern.compile("<string\\s+name=\"([^\"]+)\"[^>]*>(.*?)</string>", Pattern.DOTALL);
        final File dir = repoFile("khandaq-android-trifa/android-refimpl-app/app/src/main/res/" + folder
                                  + "/strings_names.xml").getParentFile();
        final File[] files = dir.listFiles((d, name) -> name.startsWith("strings") && name.endsWith(".xml"));
        assertNotNull(files);
        for (final File xml : files)
        {
            final Matcher m = string.matcher(new String(Files.readAllBytes(xml.toPath()), StandardCharsets.UTF_8));
            while (m.find())
            {
                byName.put(m.group(1), m.group(2).replace("\\'", "'").replace("\\\"", "\"").replace("&amp;", "&")
                                              .replace("&lt;", "<").replace("&gt;", ">"));
            }
        }
        final Map<Integer, String> byId = new HashMap<>();
        for (final Field f : R.string.class.getFields())
        {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class && byName.containsKey(f.getName()))
            {
                byId.put(f.getInt(null), byName.get(f.getName()));
            }
        }
        return id -> {
            final String v = byId.get(id);
            assertNotNull(folder + " has no string with id " + id, v);
            return v;
        };
    }
}
