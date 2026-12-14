package com.zoffcc.applications.trifa;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.ProfileRestoreTest.hex;
import static com.zoffcc.applications.trifa.ProfileRestoreTest.sha256;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4 and 7): what BackupExport writes reads back with every rule of the reader
 * every client passes the vectors with: meta first with the counts of what follows, the sections in the order of their
 * kind, a file once by its hash however many lines name it, a file not on this device named without its hash, the
 * files left out without Include files, the photos of the chats only with Include my photos; a file that changes while
 * the backup is made fails the backup.
 */
public class BackupExportTest
{
    private static final LockVault.Primitives PRIMITIVES = new LockVaultTestPrimitives();
    private static final String PASSWORD = "Sabr 2026 hikmah";
    private static final String BILAL = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036";
    private static final String GROUP = "882321A41FA5250E0D46C3157372B41EFB6B460C8D311E481CC357F8552F1DC2";
    private static final String MEMBER = "B2F10AF75048AECFB6072DCB2C6A2F44A60F7B883EC06417DD317834040C17A3";
    private static final byte[] PHOTO = "a photo of the garden".getBytes(StandardCharsets.UTF_8);
    private static final byte[] VOICE = "a voice message".getBytes(StandardCharsets.UTF_8);
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3};

    private final byte[] save;

    public BackupExportTest() throws IOException
    {
        final JsonObject people = ProfileRestoreTest.vectors().getAsJsonObject("people");
        save = hex(people.getAsJsonObject("me").get("save").getAsString());
    }

    @Test
    public void a_backup_reads_back_with_its_counts_and_each_file_once() throws IOException
    {
        final Fake source = new Fake();
        final byte[] file = written(source, new BackupExport.Choices(true, false));
        final Read read = read(file);
        assertEquals(3L, read.counts.get("chats"));
        assertEquals(6L, read.counts.get("messages"));
        assertEquals(1L, read.counts.get("files"));
        assertEquals((long) PHOTO.length, read.counts.get("fileBytes"));
        assertArrayEquals(save, read.identity);
        assertEquals(Collections.singletonList(MEMBER), read.blocked);
        // The photo forwarded to the group is in the backup once; both lines name it by its hash.
        assertEquals(Collections.singletonList(sha256(PHOTO).toUpperCase()), new ArrayList<>(read.files.keySet()));
        assertArrayEquals(PHOTO, read.files.values().iterator().next());
        int named = 0;
        for (final Map<String, Object> line : read.lines)
        {
            final Map<?, ?> f = (Map<?, ?>) line.get("file");
            if (f != null && f.containsKey("sha256"))
            {
                assertEquals(sha256(PHOTO).toUpperCase(), f.get("sha256"));
                named++;
            }
        }
        assertEquals(2, named);
        // The voice message is not on this device: its line stays, without a hash.
        assertTrue(read.lines.stream().anyMatch(l -> l.get("file") != null
                                                    && "a1b2.file.m4a".equals(((Map<?, ?>) l.get("file")).get("name"))
                                                    && !((Map<?, ?>) l.get("file")).containsKey("sha256")));
        assertEquals("the chat picture only with Include my photos", 0, read.pictures);
    }

    @Test
    public void without_include_files_no_file_is_in_the_backup_and_no_line_names_a_hash() throws IOException
    {
        final Read read = read(written(new Fake(), new BackupExport.Choices(false, false)));
        assertEquals(0L, read.counts.get("files"));
        assertTrue(read.files.isEmpty());
        for (final Map<String, Object> line : read.lines)
        {
            final Map<?, ?> f = (Map<?, ?>) line.get("file");
            assertTrue(f == null || !f.containsKey("sha256"));
        }
    }

    @Test
    public void the_photos_of_the_chats_come_only_with_include_my_photos() throws IOException
    {
        final Fake source = new Fake();
        final Read read = read(written(source, new BackupExport.Choices(true, true)));
        assertEquals(1, read.pictures);
        assertTrue(source.lookWithPhotos);
    }

    @Test
    public void a_file_that_changes_while_the_backup_is_made_fails_it() throws IOException
    {
        final Fake source = new Fake();
        source.changeAfterHash = true;
        try
        {
            written(source, new BackupExport.Choices(true, false));
            fail("a backup with a changed file was made");
        }
        catch (IOException expected)
        {
            assertEquals("a file changed while the backup was made", expected.getMessage());
        }
    }

    /**
     * Android's source reads the database again on each call and makes new handles of its files each time. The lines
     * of the second pass were not the ones hashed in the first, so no line of a file named its hash: every file of a
     * backup made on Android was in it, and none came back at its restore.
     */
    @Test
    public void a_source_that_makes_new_handles_on_each_read_still_names_each_file() throws IOException
    {
        final Fake source = new Fake();
        source.chatsInstead = Collections.singletonList(liveChat(map("chat", "person", "key", BILAL), read ->
        {
            // A handle that holds what it reads, as AndroidBackupSource's holds the path: a new one on each read.
            final byte[] stored = PHOTO.clone();
            final List<BackupExport.Line> lines = new ArrayList<>();
            lines.add(line(map("t", 1L, "from", BILAL, "file", map("name", "garden.jpg", "size", (long) PHOTO.length,
                                                                  "id", BILAL)), () -> new ByteArrayInputStream(stored)));
            return lines;
        }));
        final Read read = read(written(source, new BackupExport.Choices(true, false)));
        assertEquals(1L, read.counts.get("files"));
        assertEquals(sha256(PHOTO).toUpperCase(), ((Map<?, ?>) read.lines.get(0).get("file")).get("sha256"));
    }

    /**
     * The chats were read twice, the counts from the first read and the lines from the second: a message that came
     * meanwhile (the profile runs while the backup is made, and the files are hashed first) made a file every reader
     * refuses as damaged.
     */
    @Test
    public void a_message_that_comes_while_the_backup_is_made_leaves_it_whole() throws IOException
    {
        final Fake source = new Fake();
        source.chatsInstead = Collections.singletonList(liveChat(map("chat", "person", "key", BILAL), read ->
        {
            final List<BackupExport.Line> lines = new ArrayList<>();
            lines.add(line(map("t", 1L, "from", BILAL, "text", "Assalamu alaikum"), null));
            if (read > 0)
            {
                lines.add(line(map("t", 2L, "from", BILAL, "text", "Are you home?"), null));
            }
            return lines;
        }));
        final Read read = read(written(source, new BackupExport.Choices(true, false)));
        assertEquals(1L, read.counts.get("messages"));
        assertEquals(1, read.lines.size());
    }

    /**
     * The laid out chats wait in a sealed file of the cache, not in memory: the backup is the same byte for byte, and
     * the file is gone after it, made or failed.
     */
    @Test
    public void the_chats_wait_in_a_sealed_file_of_the_cache_and_the_backup_is_the_same() throws IOException
    {
        final java.io.File cache = java.nio.file.Files.createTempDirectory("kbk-cache").toFile();
        try
        {
            final Fake inFile = new Fake();
            inFile.spill = cache;
            final BackupExport.Choices choices = new BackupExport.Choices(true, true);
            assertArrayEquals(written(new Fake(), choices), written(inFile, choices));
            assertEquals("the chats were laid out into a file", 1, inFile.spillFilesWhileRead);
            assertEquals(0, cache.list().length);
            final Fake failing = new Fake();
            failing.spill = cache;
            failing.changeAfterHash = true;
            try
            {
                written(failing, choices);
                fail("a backup with a changed file was made");
            }
            catch (IOException expected)
            {
                assertEquals(0, cache.list().length);
            }
        }
        finally
        {
            for (final java.io.File f : cache.listFiles())
            {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            cache.delete();
        }
    }

    @Test
    public void a_text_is_whole_characters_counted_as_utf8_bytes()
    {
        // A pair is one character of four bytes; a surrogate on its own, high or low, is no text (2.5).
        assertTrue(BackupContent.text("\ud83d\ude00", 4, false));
        assertFalse(BackupContent.text("\ud83d\ude00", 3, false));
        assertFalse(BackupContent.text("a\ud800", 10, false));
        assertFalse(BackupContent.text("a\udc00b", 10, false));
        assertFalse(BackupContent.text("\udc00\ud800", 10, false));
        assertTrue(BackupContent.text("\u0627\u0644", 4, false));
        assertFalse(BackupContent.text("", 4, false));
        assertTrue(BackupContent.text("", 4, true));
    }

    /**
     * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community goes in the profile
     * section, which is written for it alone too, and comes back; a profile that never pressed it carries nothing.
     */
    @Test
    public void got_it_on_the_card_of_the_community_goes_with_the_backup() throws IOException
    {
        final Fake seen = new Fake();
        seen.hintSeen = true;
        assertTrue(read(written(seen, new BackupExport.Choices(false, false))).hintSeen);
        final Fake alone = new Fake();
        alone.hintSeen = true;
        alone.noneBlocked = true;
        final Read onlyIt = read(written(alone, new BackupExport.Choices(false, false)));
        assertTrue("the section is written for the mark alone", onlyIt.hintSeen);
        assertTrue(onlyIt.blocked.isEmpty());
        assertFalse(read(written(new Fake(), new BackupExport.Choices(false, false))).hintSeen);
        final Fake none = new Fake();
        none.noneBlocked = true;
        final Read nothing = read(written(none, new BackupExport.Choices(false, false)));
        assertFalse(nothing.hintSeen);
        assertNull("no profile section for nothing", nothing.blocked);
    }

    @Test
    public void the_name_of_a_backup_is_its_day_and_nothing_of_the_person()
    {
        assertEquals("khandaq-backup-2026-12-12.kbk",
                     PasswordBackupHelper.suggestedName(java.time.LocalDate.of(2026, 12, 12)));
    }

    // ---- the profile of the tests ----

    private final class Fake implements BackupExport.Source
    {
        boolean changeAfterHash = false;
        boolean lookWithPhotos = false;
        /** KHANDAQ (task 32): Got it on the card of Khandaq Community; and no key blocked. */
        boolean hintSeen = false;
        boolean noneBlocked = false;
        List<BackupExport.Chat> chatsInstead = null;
        java.io.File spill = null;
        int spillFilesWhileRead = -1;
        private int opened = 0;

        @Override
        public String client()
        {
            return "android";
        }

        @Override
        public String app()
        {
            return "0.2.110";
        }

        @Override
        public String name()
        {
            return "";
        }

        @Override
        public long made()
        {
            return 1765503600000L;
        }

        @Override
        public byte[] identity()
        {
            return save.clone();
        }

        @Override
        public List<String> blocked()
        {
            return noneBlocked ? Collections.emptyList() : Collections.singletonList(MEMBER);
        }

        @Override
        public boolean communityHintSeen()
        {
            return hintSeen;
        }

        @Override
        public byte[] avatar()
        {
            return null;
        }

        @Override
        public byte[] look(final boolean withPhotos)
        {
            lookWithPhotos = withPhotos;
            return null;
        }

        @Override
        public Map<String, Object> chatLooks()
        {
            final Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("kind", "photo");
            entry.put("photo", "a1b2c3d4e5f60718");
            final Map<String, Object> looks = new LinkedHashMap<>();
            looks.put(BILAL, entry);
            return looks;
        }

        @Override
        public byte[] chatPicture(final String key)
        {
            return BILAL.equals(key) ? JPEG : null;
        }

        @Override
        public java.io.File spillFolder()
        {
            return spill;
        }

        @Override
        public List<BackupExport.Chat> chats()
        {
            if (spill != null)
            {
                spillFilesWhileRead = spill.list().length;
            }
            if (chatsInstead != null)
            {
                return chatsInstead;
            }
            final BackupExport.FileBytes photo = () ->
            {
                opened++;
                // The second read (pass 2) of a file that changed meanwhile.
                return new ByteArrayInputStream(changeAfterHash && opened > 1 ? VOICE : PHOTO);
            };
            final BackupExport.FileBytes gone = () -> null;
            // The same photo kept twice on the device (forwarded into the group): one file section by its hash.
            final BackupExport.FileBytes photoCopy = () -> new ByteArrayInputStream(PHOTO);
            final List<BackupExport.Chat> chats = new ArrayList<>();
            chats.add(chat(map("chat", "person", "key", BILAL, "alias", "Bilal (work)", "pinned", true),
                           line(map("t", 1L, "from", BILAL, "text", "Assalamu alaikum"), null),
                           line(map("t", 2L, "from", BILAL, "file", map("name", "garden.jpg", "size", (long) PHOTO.length,
                                                                       "id", BILAL)), photo),
                           line(map("t", 3L, "from", "me", "file", map("name", "a1b2.file.m4a", "size", 15L, "id", GROUP),
                                    "state", "sent"), gone),
                           line(map("t", 4L, "from", "me", "call", map("seconds", 95L, "answered", true)), null)));
            chats.add(chat(map("chat", "group", "key", GROUP, "name", "Study circle"),
                           line(map("t", 5L, "from", "me", "file", map("name", "garden.jpg",
                                                                      "size", (long) PHOTO.length, "id", MEMBER),
                                    "state", "delivered"), photoCopy)));
            chats.add(chat(map("chat", "saved"), line(map("t", 6L, "from", "me", "text", "milk, dates"), null)));
            return chats;
        }
    }

    private static BackupExport.Chat chat(final Map<String, Object> header, final BackupExport.Line... lines)
    {
        return new BackupExport.Chat()
        {
            @Override
            public Map<String, Object> header()
            {
                return header;
            }

            @Override
            public void lines(final BackupExport.LineSink sink) throws IOException
            {
                for (final BackupExport.Line line : lines)
                {
                    sink.line(new BackupExport.Line(new LinkedHashMap<>(line.line), line.file));
                }
            }
        };
    }

    /** A chat read from a live store: {@code read} gets how many times it was read before and makes its lines anew. */
    private static BackupExport.Chat liveChat(final Map<String, Object> header,
                                              final java.util.function.IntFunction<List<BackupExport.Line>> read)
    {
        final int[] reads = {0};
        return new BackupExport.Chat()
        {
            @Override
            public Map<String, Object> header()
            {
                return header;
            }

            @Override
            public void lines(final BackupExport.LineSink sink) throws IOException
            {
                for (final BackupExport.Line line : read.apply(reads[0]++))
                {
                    sink.line(line);
                }
            }
        };
    }

    private static BackupExport.Line line(final Map<String, Object> line, final BackupExport.FileBytes file)
    {
        return new BackupExport.Line(line, file);
    }

    private static Map<String, Object> map(final Object... pairs)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2)
        {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private static byte[] written(final BackupExport.Source source, final BackupExport.Choices choices)
            throws IOException
    {
        final ByteArrayOutputStream file = new ByteArrayOutputStream();
        final BackupV2.Writer writer = new BackupV2.Writer(file, PRIMITIVES, PASSWORD, new byte[16], new byte[16], 1, 8);
        try
        {
            BackupExport.write(source, choices, writer, null);
        }
        catch (IOException e)
        {
            writer.abandon();
            throw e;
        }
        writer.close();
        return file.toByteArray();
    }

    /** What the reader of the vectors takes from a file. */
    private static final class Read implements BackupContent.Sink
    {
        Map<?, ?> counts;
        byte[] identity;
        List<String> blocked;
        boolean hintSeen;
        int pictures;
        final List<Map<String, Object>> lines = new ArrayList<>();
        final Map<String, byte[]> files = new LinkedHashMap<>();
        private ByteArrayOutputStream file;

        @Override
        public void meta(final Map<String, Object> meta)
        {
            counts = (Map<?, ?>) meta.get("counts");
        }

        @Override
        public void identity(final byte[] save)
        {
            identity = save.clone();
        }

        @Override
        public void communityHintSeen()
        {
            hintSeen = true;
        }

        @Override
        public void profile(final List<String> keys)
        {
            blocked = keys;
        }

        @Override
        public void avatar(final byte[] picture, final String kind)
        {
        }

        @Override
        public void appearance(final KqExchange.Read read, final byte[] bytes)
        {
        }

        @Override
        public void chatLooks(final Map<String, Object> entries)
        {
        }

        @Override
        public void chatPicture(final String key, final byte[] jpeg)
        {
            pictures++;
        }

        @Override
        public void chat(final Map<String, Object> header)
        {
        }

        @Override
        public void message(final Map<String, Object> message)
        {
            lines.add(message);
        }

        @Override
        public void chatEnd(final int skipped)
        {
        }

        @Override
        public OutputStream file(final String sha256)
        {
            file = new ByteArrayOutputStream();
            return file;
        }

        @Override
        public void fileEnd(final String sha256, final long size)
        {
            files.put(sha256, file.toByteArray());
        }
    }

    private static Read read(final byte[] file) throws IOException
    {
        final Read read = new Read();
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file), PRIMITIVES, PASSWORD))
        {
            BackupContent.read(reader, read);
            assertEquals(-1, reader.read());
        }
        return read;
    }
}
