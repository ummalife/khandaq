package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity CNT-03): what the codes of one picture give on Android (QrCodes), against the shared vectors of
 * docs/LINKS.md section 7, read from the repository (tools/links/qr_vectors.json), never from a copy, as the desktop's
 * airqr_test reads them; and the limits of a picture's size. QrCodes is reached by its name: missing, each test fails
 * as an assertion that names it.
 */
public class QrCodesTest
{
    private static final String VECTORS = "../../../tools/links/qr_vectors.json";
    private static final List<String> OUTCOMES = Arrays.asList("link", "id", "key", "refused", "not_khandaq",
                                                               "no_code");

    private static JsonObject doc;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
    }

    @Test
    public void every_vector_gives_what_every_client_gives()
    {
        final List<String> failures = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        int n = 0;
        for (final JsonElement e : doc.getAsJsonArray("cases"))
        {
            final JsonObject vector = e.getAsJsonObject();
            final JsonObject got = asJson(read(texts(vector)));
            if (!got.equals(vector.getAsJsonObject("expect")))
            {
                failures.add(vector.get("id").getAsString() + ": " + got + ", want " + vector.get("expect"));
            }
            seen.add(got.get("outcome").getAsString());
            n++;
        }
        assertEquals(String.join("\n", failures), 0, failures.size());
        assertEquals(33, n);
        assertEquals(new HashSet<>(OUTCOMES), seen);
    }

    @Test
    public void the_limits_are_those_of_the_contract()
    {
        assertEquals(doc.get("contract_version").getAsInt(), ((Number) constant("CONTRACT_VERSION")).intValue());
        assertEquals(doc.get("max_pixels").getAsLong(), ((Number) constant("MAX_PIXELS")).longValue());
        assertEquals(doc.get("max_side").getAsInt(), ((Number) constant("MAX_SIDE")).intValue());
    }

    @Test
    public void the_link_of_a_code_is_kept_and_nothing_else()
    {
        // The word of a link of ours, for the router, which reads links itself; what a code not ours says (a Wi-Fi
        // password) is never kept. Each field belongs to its outcome only.
        for (final JsonElement e : doc.getAsJsonArray("cases"))
        {
            final JsonObject vector = e.getAsJsonObject();
            final String id = vector.get("id").getAsString();
            final List<String> texts = texts(vector);
            final Object outcome = read(texts);
            final String kind = kindOf(outcome);
            final boolean ours = kind.equals("link") || kind.equals("refused");
            assertEquals(id, ours, field(outcome, "text") != null);
            assertEquals(id, kind.equals("link"), field(outcome, "link") != null);
            assertEquals(id, kind.equals("id") || kind.equals("key"), field(outcome, "value") != null);
            assertEquals(id, kind.equals("refused"), field(outcome, "message") != null);
            if (!ours)
            {
                continue;
            }
            final String text = (String) field(outcome, "text");
            assertTrue(id, String.join("\n", texts).contains(text));
            final KhandaqLink.Result again = KhandaqLink.findLink(text);
            if (kind.equals("link"))
            {
                assertEquals(id, ((KhandaqLink.Result) field(outcome, "link")).canonical, again.canonical);
            }
            else
            {
                assertEquals(id, field(outcome, "message"), again.message());
            }
        }
        // In the words of one code: the link that opens, though a refused one comes first; else the first refused.
        final String cut = first("cut");
        final String newer = first("newer");
        final String person = first("person");
        final Object opens = read(Collections.singletonList("Here: " + cut + " or " + person + "."));
        assertEquals("link", kindOf(opens));
        assertEquals(person, field(opens, "text"));
        final Object refused = read(Collections.singletonList(cut + " " + newer));
        assertEquals(KhandaqLink.MESSAGE_DAMAGED, field(refused, "message"));
        assertEquals(cut, field(refused, "text"));
        // A look's link, at which the parser stops: refused as of a newer version, its word kept whole for the router,
        // which opens the preview of Appearance with it.
        final String body = "1.eyJ0aGVtZSI6InNhbmQifQ";
        final String look = "https://khandaq.org/a#" + body + "." + KhandaqLink.linkCheck("a", body);
        final Object appearance = read(Arrays.asList("My look: " + look, "WIFI:S:home;P:x;;"));
        assertEquals("refused", kindOf(appearance));
        assertEquals(KhandaqLink.MESSAGE_UPDATE, field(appearance, "message"));
        assertEquals(look, field(appearance, "text"));
        assertNull(field(read(Collections.singletonList("WIFI:S:home;T:WPA;P:secret;;")), "text"));
    }

    @Test
    public void a_field_takes_the_id_of_a_person_the_key_of_a_group_or_the_bare_hex()
    {
        // What New contact and Join a group put in their field: never the hex of words or of a refused link.
        assertEquals(KhandaqLink.findLink(first("person")).toxId, hex(read(texts(vector("person")))));
        assertEquals(KhandaqLink.findLink(first("group")).groupKey, hex(read(texts(vector("group")))));
        assertEquals(vector("bare-id-lower-lines").getAsJsonObject("expect").get("tox_id").getAsString(),
                     hex(read(texts(vector("bare-id-lower-lines")))));
        assertEquals(vector("bare-key").getAsJsonObject("expect").get("key").getAsString(),
                     hex(read(texts(vector("bare-key")))));
        for (final String id : new String[]{"wrong-check", "id-in-words", "id-in-foreign-link", "wifi", "none"})
        {
            assertNull(id, hex(read(texts(vector(id)))));
        }
    }

    @Test
    public void a_picture_past_its_pixels_is_refused_and_one_past_its_side_is_read_smaller()
    {
        assertFalse(tooManyPixels(8000, 5000));
        assertTrue(tooManyPixels(8000, 5001));
        assertFalse(tooManyPixels(40_000_000, 1));
        assertTrue(tooManyPixels(40_000_001, 1));
        assertTrue(tooManyPixels(Integer.MAX_VALUE, Integer.MAX_VALUE));
        // The longer side brought down to the limit in proportion, the shorter cut to whole pixels and never under one,
        // as the desktop's picture is scaled (Qt::KeepAspectRatio).
        assertArrayEquals(new int[]{2560, 1920}, withinMaxSide(2560, 1920));
        assertArrayEquals(new int[]{2560, 1440}, withinMaxSide(5120, 2880));
        assertArrayEquals(new int[]{1440, 2560}, withinMaxSide(2880, 5120));
        assertArrayEquals(new int[]{2560, 2560}, withinMaxSide(4000, 4000));
        assertArrayEquals(new int[]{2560, 853}, withinMaxSide(3000, 1000));
        assertArrayEquals(new int[]{2560, 1}, withinMaxSide(30000, 1));
        // Decoded at the largest power of two that keeps the longer side at the limit or more: a picture is scaled
        // down from at most twice what it is read at, and never decoded whole when it is larger.
        assertEquals(1, sampleSize(4000, 3000));
        assertEquals(1, sampleSize(5119, 10));
        assertEquals(2, sampleSize(5120, 10));
        assertEquals(2, sampleSize(10, 6000));
        assertEquals(4, sampleSize(10240, 3000));
    }

    // ---- the vectors ----

    private static JsonObject vector(final String id)
    {
        for (final JsonElement e : doc.getAsJsonArray("cases"))
        {
            if (e.getAsJsonObject().get("id").getAsString().equals(id))
            {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError("no vector " + id);
    }

    private static List<String> texts(final JsonObject vector)
    {
        final List<String> texts = new ArrayList<>();
        for (final JsonElement text : vector.getAsJsonArray("texts"))
        {
            texts.add(text.getAsString());
        }
        return texts;
    }

    /** The text of the first code of a vector. */
    private static String first(final String id)
    {
        return texts(vector(id)).get(0);
    }

    /** What an outcome is, as the vectors write it. */
    private static JsonObject asJson(final Object outcome)
    {
        final JsonObject json = new JsonObject();
        final String kind = kindOf(outcome);
        json.addProperty("outcome", kind);
        if (kind.equals("link"))
        {
            final KhandaqLink.Result link = (KhandaqLink.Result) field(outcome, "link");
            json.addProperty("kind", link.kind);
            json.addProperty("canonical", link.canonical);
        }
        else if (kind.equals("id"))
        {
            json.addProperty("tox_id", (String) field(outcome, "value"));
        }
        else if (kind.equals("key"))
        {
            json.addProperty("key", (String) field(outcome, "value"));
        }
        else if (kind.equals("refused"))
        {
            json.addProperty("message", (String) field(outcome, "message"));
        }
        return json;
    }

    private static String kindOf(final Object outcome)
    {
        return String.valueOf(field(outcome, "kind")).toLowerCase(Locale.ROOT);
    }

    // ---- QrCodes, by its name ----

    private static Object read(final List<String> texts)
    {
        return invoke(codes(), null, "read", new Class<?>[]{List.class}, texts);
    }

    private static String hex(final Object outcome)
    {
        return (String) invoke(outcome.getClass(), outcome, "hex", new Class<?>[0]);
    }

    private static boolean tooManyPixels(final long width, final long height)
    {
        return (Boolean) invoke(codes(), null, "tooManyPixels", new Class<?>[]{long.class, long.class}, width,
                                height);
    }

    private static int[] withinMaxSide(final int width, final int height)
    {
        return (int[]) invoke(codes(), null, "withinMaxSide", new Class<?>[]{int.class, int.class}, width, height);
    }

    private static int sampleSize(final int width, final int height)
    {
        return (Integer) invoke(codes(), null, "sampleSize", new Class<?>[]{int.class, int.class}, width, height);
    }

    private static Class<?> codes()
    {
        try
        {
            return Class.forName(QrCodesTest.class.getPackage().getName() + ".QrCodes");
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("no QrCodes (docs/LINKS.md section 7)");
        }
    }

    private static Object constant(final String name)
    {
        return field(codes(), null, name);
    }

    private static Object field(final Object outcome, final String name)
    {
        return field(outcome.getClass(), outcome, name);
    }

    private static Object field(final Class<?> owner, final Object target, final String name)
    {
        try
        {
            final Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        }
        catch (NoSuchFieldException e)
        {
            throw new AssertionError("no " + owner.getSimpleName() + "." + name + " (docs/LINKS.md section 7)");
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    private static Object invoke(final Class<?> owner, final Object target, final String name, final Class<?>[] types,
                                 final Object... args)
    {
        final Method method;
        try
        {
            method = owner.getDeclaredMethod(name, types);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no " + owner.getSimpleName() + "." + name + " (docs/LINKS.md section 7)");
        }
        method.setAccessible(true);
        try
        {
            return method.invoke(target, args);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }
}
