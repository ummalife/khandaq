package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.ProfileRestoreTest.hex;
import static com.zoffcc.applications.trifa.ProfileRestoreTest.sha256;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2 and 4, section 11): Android's reader and writer of version 2 held to every
 * vector of tools/profile-backup/profile_backup_vectors.json: the key derivations, the rule of a new password, the
 * first bytes, the chunk streams written with the vectors' salt and prefix and read back, the edits of a stream of
 * three chunks, the whole backups and what a restore reads from them, and every refusal with its code. Argon2id and
 * XChaCha20-Poly1305 are the JVM's stand-ins (LockVaultTestPrimitives), held to libsodium's answers by the same
 * vectors; the look and the chat looks are read by the app's own readers (KqExchange, KqBackground), hence Robolectric.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BackupV2Test
{
    private static final LockVault.Primitives PRIMITIVES = new LockVaultTestPrimitives();
    private static final String MADE_BY_CLIENTS = "../../../tools/profile-backup/made_by_clients.json";

    private final JsonObject vectors;
    private final JsonObject sealedWith;

    public BackupV2Test() throws IOException
    {
        vectors = ProfileRestoreTest.vectors();
        sealedWith = vectors.getAsJsonObject("sealedWith");
    }

    @Test
    public void every_key_derivation_is_libsodium_s() throws IOException
    {
        int cases = 0;
        for (final JsonElement element : vectors.getAsJsonArray("kdf"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final String password = c.get("password").getAsString();
            assertEquals(name, c.get("passwordUtf8").getAsString(), lower(LockVault.normalizePassword(password)));
            final byte[] salt = hex(c.get("salt").getAsString());
            final int t = c.get("t").getAsInt();
            final int m = c.get("m").getAsInt();
            assertEquals(name, c.get("x").getAsString(),
                         lower(PRIMITIVES.argon2id(LockVault.normalizePassword(password), salt, t, m)));
            final BackupV2.Keys keys = BackupV2.keys(PRIMITIVES, password, salt, t, m);
            assertEquals(name, c.get("dataKey").getAsString(), lower(keys.data));
            assertEquals(name, c.get("check").getAsString(), lower(keys.check));
            cases++;
        }
        assertEquals(5, cases);
    }

    @Test
    public void a_new_backup_password_follows_the_rule_of_every_new_password()
    {
        for (final JsonElement element : vectors.getAsJsonArray("passwords"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String expected = c.get("problem").isJsonNull() ? null : c.get("problem").getAsString();
            assertEquals(c.get("password").getAsString(), expected,
                         LockVault.passwordProblem(c.get("password").getAsString()));
        }
    }

    @Test
    public void import_profile_tells_a_file_by_its_first_bytes()
    {
        for (final JsonElement element : vectors.getAsJsonArray("kindOfFile"))
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(c.get("head").getAsString(), c.get("kind").getAsString(),
                         BackupV2.kindOfFile(hex(c.get("head").getAsString())));
        }
        assertEquals(1, BackupV2.schemeOf(hex("4b4851424b310a01")));
        assertEquals(2, BackupV2.schemeOf(hex("4b4851424b310a02")));
        assertEquals(-1, BackupV2.schemeOf(hex("4b4851424b310a")));
    }

    @Test
    public void every_chunk_stream_is_written_byte_for_byte_and_read_back() throws IOException
    {
        int cases = 0;
        for (final JsonElement element : vectors.getAsJsonArray("chunks"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] content = pattern(c.get("contentSize").getAsInt());
            final byte[] file = sealed(content);
            assertEquals(name, c.get("fileSize").getAsLong(), file.length);
            assertEquals(name, c.get("sha256").getAsString(), sha256(file));
            assertEquals(name, c.get("header").getAsString(), lower(Arrays.copyOf(file, BackupV2.HEADER_SIZE)));
            assertEquals(name, c.get("tail").getAsString(), lower(Arrays.copyOfRange(file, file.length - 40,
                                                                                       file.length)));
            if (c.has("file"))
            {
                assertEquals(name, c.get("file").getAsString(), lower(file));
            }
            assertArrayEquals(name, content, open(file, sealedWith.get("password").getAsString()));
            cases++;
        }
        assertEquals(7, cases);
    }

    @Test
    public void a_stream_of_three_chunks_edited_in_any_way_is_damaged() throws IOException
    {
        final byte[] base = sealed(pattern(131077));
        final List<byte[]> chunks = new ArrayList<>();
        for (int at = BackupV2.HEADER_SIZE; at < base.length; )
        {
            final int length = (int) BackupV2.u32(base, at + 1);
            chunks.add(Arrays.copyOfRange(base, at, at + 5 + length + BackupV2.TAG));
            at += 5 + length + BackupV2.TAG;
        }
        assertEquals(3, chunks.size());
        int cases = 0;
        for (final JsonElement element : vectors.getAsJsonArray("multiChunk"))
        {
            final JsonObject c = element.getAsJsonObject();
            final JsonObject edit = c.getAsJsonObject("edit");
            final List<byte[]> edited = new ArrayList<>(chunks);
            if (edit.has("drop"))
            {
                for (final JsonElement index : edit.getAsJsonArray("drop"))
                {
                    edited.remove(index.getAsInt());
                }
            }
            if (edit.has("swap"))
            {
                final int a = edit.getAsJsonArray("swap").get(0).getAsInt();
                final int b = edit.getAsJsonArray("swap").get(1).getAsInt();
                edited.set(a, chunks.get(b));
                edited.set(b, chunks.get(a));
            }
            if (edit.has("cutAfter"))
            {
                edited.subList(edit.get("cutAfter").getAsInt() + 1, edited.size()).clear();
            }
            if (edit.has("flagLast"))
            {
                final int index = edit.get("flagLast").getAsInt();
                final byte[] chunk = edited.get(index).clone();
                chunk[0] = 1;
                edited.set(index, chunk);
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(base, 0, BackupV2.HEADER_SIZE);
            for (final byte[] chunk : edited)
            {
                out.write(chunk);
            }
            final byte[] file = out.toByteArray();
            assertEquals(c.get("case").getAsString(), c.get("sha256").getAsString(), sha256(file));
            assertEquals(c.get("case").getAsString(), c.get("code").getAsString(),
                         refusal(file, sealedWith.get("password").getAsString()));
            cases++;
        }
        assertEquals(4, cases);
    }

    @Test
    public void every_whole_backup_reads_as_the_reference_reads_it() throws IOException
    {
        int cases = 0;
        for (final JsonElement element : vectors.getAsJsonArray("backups"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] file = hex(c.get("file").getAsString());
            final Recorder reads = new Recorder();
            try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file), PRIMITIVES,
                                                              c.get("password").getAsString()))
            {
                final BackupContent.Summary summary = BackupContent.read(reader, reads);
                reads.out.addProperty("unknownSections", summary.unknownSections);
                // The end of the stream was read: nothing after the last chunk.
                assertEquals(-1, reader.read());
            }
            assertSame(name, c.getAsJsonObject("reads"), reads.out);
            cases++;
        }
        assertEquals(5, cases);
    }

    @Test
    public void every_refusal_has_its_code() throws IOException
    {
        int cases = 0;
        for (final JsonElement element : vectors.getAsJsonArray("refusals"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] file;
            if (c.has("file"))
            {
                file = hex(c.get("file").getAsString());
            }
            else
            {
                final ByteArrayOutputStream content = new ByteArrayOutputStream();
                for (final JsonElement part : c.getAsJsonArray("contentParts"))
                {
                    final JsonObject p = part.getAsJsonObject();
                    if (p.has("hex"))
                    {
                        content.write(hex(p.get("hex").getAsString()));
                    }
                    else
                    {
                        final byte[] repeated = new byte[p.get("count").getAsInt()];
                        Arrays.fill(repeated, (byte) Integer.parseInt(p.get("byte").getAsString(), 16));
                        content.write(repeated);
                    }
                }
                file = sealed(content.toByteArray());
                assertEquals(name, c.get("sha256").getAsString(), sha256(file));
            }
            assertEquals(name, c.get("code").getAsString(), refusal(file, c.get("password").getAsString()));
            cases++;
        }
        assertEquals(49, cases);
    }

    @Test
    public void a_version_1_file_is_told_apart_before_a_password_is_asked() throws IOException
    {
        final byte[] v1 = hex(vectors.getAsJsonObject("v1").get("file").getAsString());
        try
        {
            BackupV2.readHeader(Arrays.copyOf(v1, BackupV2.HEADER_SIZE));
            fail("version 1 read as version 2");
        }
        catch (BackupV2.Refused e)
        {
            assertEquals(BackupV2.Refused.ANDROID_V1, e.code);
        }
    }

    @Test
    public void meta_comes_first_and_is_read_alone() throws IOException
    {
        final JsonObject c = vectors.getAsJsonArray("backups").get(1).getAsJsonObject();
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(hex(c.get("file").getAsString())),
                                                          PRIMITIVES, c.get("password").getAsString()))
        {
            final Map<String, Object> meta = BackupContent.readMeta(reader);
            assertEquals("ios", meta.get("client"));
            assertEquals("Amina", meta.get("name"));
            assertEquals(3L, ((Map<?, ?>) meta.get("counts")).get("chats"));
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): every line of the vectors with a key of auto-delete reads as the
     * reference reads it: what reads is kept, what does not is left out and the line still read (the default of the
     * profile, which the sink takes as a number, is 0 then: off); and the whole backup of the vectors reads as they
     * say.
     */
    @Test
    public void every_line_of_auto_delete_reads_as_the_reference_reads_it() throws IOException
    {
        final JsonObject autoDelete = vectors.getAsJsonObject("autoDelete");
        final Gson gson = new Gson();
        int cases = 0;
        int kept = 0;
        for (final JsonElement element : autoDelete.getAsJsonArray("lines"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            switch (c.get("section").getAsString())
            {
                case "profile":
                    assertEquals(name, reads.has("autoDeleteDefault") ? reads.get("autoDeleteDefault").getAsLong()
                                                                      : 0L,
                                 BackupContent.checkAutoDeleteDefault(line));
                    kept += reads.has("autoDeleteDefault") ? 1 : 0;
                    break;
                case "chat":
                    assertSame(name, reads, gson.toJsonTree(BackupContent.checkChatHeader(line)));
                    kept += reads.has("autoDelete") || reads.has("autoDeleteOwn") ? 1 : 0;
                    break;
                default:
                    assertSame(name, reads,
                               gson.toJsonTree(BackupContent.checkMessage(line, c.get("chat").getAsString())));
                    kept += reads.has("expires") ? 1 : 0;
                    break;
            }
            cases++;
        }
        assertEquals(34, cases);
        assertEquals("both ways taken", 10, kept);

        final JsonObject whole = autoDelete.getAsJsonObject("backup");
        final Recorder reads = new Recorder();
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(hex(whole.get("file").getAsString())),
                                                          PRIMITIVES, whole.get("password").getAsString()))
        {
            final BackupContent.Summary summary = BackupContent.read(reader, reads);
            reads.out.addProperty("unknownSections", summary.unknownSections);
        }
        assertSame(whole.get("case").getAsString(), whole.getAsJsonObject("reads"), reads.out);
    }

    /**
     * KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): each line of the vectors with sentAt reads as the reference reads
     * it: the time a file of a member of a group said it was sent is kept from 1 to t, and left out otherwise and on any
     * other line, the line still read.
     */
    @Test
    public void every_line_with_the_time_a_file_said_reads_as_the_reference_reads_it() throws IOException
    {
        final Gson gson = new Gson();
        int cases = 0;
        int kept = 0;
        for (final JsonElement element : vectors.getAsJsonObject("fileSent").getAsJsonArray("lines"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            assertSame(name, reads, gson.toJsonTree(BackupContent.checkMessage(line, c.get("chat").getAsString())));
            kept += reads.has("sentAt") ? 1 : 0;
            cases++;
        }
        assertEquals(9, cases);
        assertEquals("both ways taken", 2, kept);
    }

    /**
     * The backups the clients' own writers made (tools/profile-backup/made_by_clients.json: iOS's Export profile by
     * hand and its writer in a test, the desktop's writer and Android's own in a test): Android's reader takes them and
     * reads what the reference reads from them, the same identity and so the same ID, every chat and line (a text not
     * sent among them) and every file by its hash.
     */
    @Test
    public void every_backup_another_client_made_reads_as_the_reference_reads_it() throws IOException
    {
        final File file = new File(MADE_BY_CLIENTS);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject made = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                  StandardCharsets.UTF_8)).getAsJsonObject();
        int cases = 0;
        int unsent = 0;
        final java.util.Set<String> clients = new java.util.TreeSet<>();
        for (final JsonElement element : made.getAsJsonArray("backups"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            clients.add(c.get("client").getAsString());
            final Recorder reads = new Recorder();
            try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(hex(c.get("file").getAsString())),
                                                              PRIMITIVES, c.get("password").getAsString()))
            {
                final BackupContent.Summary summary = BackupContent.read(reader, reads);
                reads.out.addProperty("unknownSections", summary.unknownSections);
                assertEquals(name, -1, reader.read());
            }
            assertSame(name, c.getAsJsonObject("reads"), reads.out);
            assertEquals(name, c.get("client").getAsString(),
                         reads.out.getAsJsonObject("meta").get("client").getAsString());
            assertEquals(name, c.get("public").getAsString(), publicKeyOf(reads.save));
            for (final JsonElement chat : reads.out.getAsJsonArray("chats"))
            {
                for (final JsonElement line : chat.getAsJsonObject().getAsJsonArray("messages"))
                {
                    final JsonElement state = line.getAsJsonObject().get("state");
                    unsent += state != null && "unsent".equals(state.getAsString()) ? 1 : 0;
                }
            }
            cases++;
        }
        assertEquals(5, cases);
        assertEquals(new java.util.TreeSet<>(java.util.Arrays.asList("android", "desktop", "ios")), clients);
        // iOS's Export profile, Android's writer, Android's Export profile by hand and the desktop's each hold one.
        assertEquals(4, unsent);
    }

    // ---- helpers ----

    /** The public key a plain Tox save holds, in upper case: its section of type 1 (nospam, public key, secret key). */
    private static String publicKeyOf(final byte[] save)
    {
        int at = 8;
        while (at + 8 <= save.length)
        {
            final int length = (save[at] & 0xff) | (save[at + 1] & 0xff) << 8 | (save[at + 2] & 0xff) << 16
                               | (save[at + 3] & 0xff) << 24;
            final int kind = (save[at + 4] & 0xff) | (save[at + 5] & 0xff) << 8;
            if (kind == 1)
            {
                final StringBuilder out = new StringBuilder();
                for (int i = at + 8 + 4; i < at + 8 + 36; i++)
                {
                    out.append(String.format(java.util.Locale.ROOT, "%02X", save[i] & 0xff));
                }
                return out.toString();
            }
            at += 8 + length;
        }
        return "";
    }

    /** What a restore read, in the shape of the reference's read_content. */
    private static final class Recorder implements BackupContent.Sink
    {
        final JsonObject out = new JsonObject();
        private final JsonArray chats = new JsonArray();
        private final JsonObject pictures = new JsonObject();
        private final JsonObject files = new JsonObject();
        private JsonObject chat;
        private JsonArray messages;
        private final Gson gson = new com.google.gson.GsonBuilder().serializeNulls().create();
        byte[] save;

        Recorder()
        {
            out.addProperty("ok", true);
            out.add("profile", JsonNull.INSTANCE);
            out.add("avatar", JsonNull.INSTANCE);
            out.add("appearance", JsonNull.INSTANCE);
            out.add("chatLooks", JsonNull.INSTANCE);
            out.add("chatPictures", pictures);
            out.add("chats", chats);
            out.add("files", files);
        }

        @Override
        public void meta(final Map<String, Object> meta)
        {
            out.add("meta", gson.toJsonTree(meta));
        }

        @Override
        public void identity(final byte[] save)
        {
            this.save = save;
            out.addProperty("identitySha256", sha256(save));
        }

        @Override
        public void profile(final List<String> blocked)
        {
            final JsonObject profile = new JsonObject();
            profile.add("blocked", gson.toJsonTree(blocked));
            out.add("profile", profile);
        }

        @Override
        public void autoDeleteDefault(final long seconds)
        {
            // The sink is given 0 for a default that is not there or does not read: off either way.
            if (seconds > 0 && out.get("profile").isJsonObject())
            {
                out.getAsJsonObject("profile").addProperty("autoDeleteDefault", seconds);
            }
        }

        @Override
        public void avatar(final byte[] picture, final String kind)
        {
            out.addProperty("avatar", kind);
        }

        @Override
        public void appearance(final KqExchange.Read read, final byte[] file)
        {
            final JsonObject look = new JsonObject();
            look.addProperty("ok", read.ok);
            if (read.ok)
            {
                look.add("look", gson.toJsonTree(read.look));
                look.addProperty("picture", read.picture != null);
            }
            else
            {
                look.addProperty("code", read.code);
            }
            out.add("appearance", look);
        }

        @Override
        public void chatLooks(final Map<String, Object> entries)
        {
            final JsonObject looks = new JsonObject();
            for (final Map.Entry<String, Object> entry : entries.entrySet())
            {
                looks.add(entry.getKey(), background(entry.getValue()));
            }
            out.add("chatLooks", looks);
        }

        @Override
        public void chatPicture(final String key, final byte[] jpeg)
        {
            pictures.addProperty(key, jpeg.length);
        }

        @Override
        public void chat(final Map<String, Object> header)
        {
            chat = new JsonObject();
            chat.add("header", gson.toJsonTree(header));
            messages = new JsonArray();
            chat.add("messages", messages);
        }

        @Override
        public void message(final Map<String, Object> message)
        {
            messages.add(gson.toJsonTree(message));
        }

        @Override
        public void chatEnd(final int skipped)
        {
            chat.addProperty("skipped", skipped);
            chats.add(chat);
        }

        @Override
        public OutputStream file(final String sha256)
        {
            return null;
        }

        @Override
        public void fileEnd(final String sha256, final long size)
        {
            files.addProperty(sha256, size);
        }
    }

    /** An entry of the per-chat map as derive.read_background gives it, through the app's KqBackground.read. */
    private static JsonElement background(final Object entry)
    {
        final KqBackground.Background b = KqBackground.read(toJson(entry));
        final JsonObject out = new JsonObject();
        out.addProperty("kind", b.kind);
        switch (b.kind)
        {
            case "solid":
            {
                final JsonObject colour = new JsonObject();
                colour.addProperty("light", b.colourLight);
                colour.addProperty("dark", b.colourDark);
                out.add("colour", colour);
                out.addProperty("brightness", b.brightness);
                break;
            }
            case "gradient":
                out.addProperty("gradient", b.gradient);
                out.addProperty("brightness", b.brightness);
                break;
            case "pattern":
                out.addProperty("pattern", b.pattern);
                out.addProperty("intensity", b.intensity);
                out.addProperty("scale", b.scale);
                out.addProperty("brightness", b.brightness);
                break;
            case "photo":
            {
                out.addProperty("photo", b.photo);
                final JsonObject dim = new JsonObject();
                dim.addProperty("light", b.dimLight);
                dim.addProperty("dark", b.dimDark);
                out.add("dim", dim);
                out.addProperty("blur", b.blur);
                break;
            }
            default:
                break;
        }
        return out;
    }

    private static Object toJson(final Object value)
    {
        try
        {
            return value instanceof Map ? new JSONObject(new String(BackupContent.json(value), StandardCharsets.UTF_8))
                                        : value;
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    /** Two JSON values alike: numbers by their value (1 and 1.0 alike), everything else exactly. */
    private static void assertSame(final String where, final JsonElement expected, final JsonElement actual)
    {
        if (expected.isJsonObject())
        {
            assertTrue(where + ": not an object: " + actual, actual.isJsonObject());
            assertEquals(where + " keys", expected.getAsJsonObject().keySet(), actual.getAsJsonObject().keySet());
            for (final String key : expected.getAsJsonObject().keySet())
            {
                assertSame(where + "." + key, expected.getAsJsonObject().get(key), actual.getAsJsonObject().get(key));
            }
        }
        else if (expected.isJsonArray())
        {
            assertTrue(where + ": not a list: " + actual, actual.isJsonArray());
            assertEquals(where + " size", expected.getAsJsonArray().size(), actual.getAsJsonArray().size());
            for (int i = 0; i < expected.getAsJsonArray().size(); i++)
            {
                assertSame(where + "[" + i + "]", expected.getAsJsonArray().get(i), actual.getAsJsonArray().get(i));
            }
        }
        else if (expected.isJsonPrimitive() && ((JsonPrimitive) expected).isNumber())
        {
            assertTrue(where + ": not a number: " + actual, actual.isJsonPrimitive()
                                                            && ((JsonPrimitive) actual).isNumber());
            assertEquals(where, expected.getAsDouble(), actual.getAsDouble(), 1e-9);
        }
        else
        {
            assertEquals(where, expected, actual);
        }
    }

    private byte[] sealed(final byte[] content) throws IOException
    {
        final ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (BackupV2.Writer writer = new BackupV2.Writer(file, PRIMITIVES, sealedWith.get("password").getAsString(),
                                                          hex(sealedWith.get("salt").getAsString()),
                                                          hex(sealedWith.get("prefix").getAsString()),
                                                          sealedWith.get("t").getAsInt(),
                                                          sealedWith.get("m").getAsInt()))
        {
            writer.write(content);
        }
        return file.toByteArray();
    }

    private static byte[] open(final byte[] file, final String password) throws IOException
    {
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file), PRIMITIVES, password))
        {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buf = new byte[1000];
            int n;
            while ((n = reader.read(buf)) >= 0)
            {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** The code a restore refuses a file with: the stream and then the content read to their ends. */
    private static String refusal(final byte[] file, final String password) throws IOException
    {
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file), PRIMITIVES, password))
        {
            BackupContent.read(reader, new Recorder());
            return null;
        }
        catch (BackupV2.Refused refused)
        {
            return refused.code;
        }
    }

    private static byte[] pattern(final int size)
    {
        final byte[] out = new byte[size];
        for (int i = 0; i < size; i++)
        {
            out[i] = (byte) ((7L * i + 3) % 251);
        }
        return out;
    }

    private static String lower(final byte[] bytes)
    {
        return BackupContent.hex(bytes).toLowerCase(java.util.Locale.ROOT);
    }
}
