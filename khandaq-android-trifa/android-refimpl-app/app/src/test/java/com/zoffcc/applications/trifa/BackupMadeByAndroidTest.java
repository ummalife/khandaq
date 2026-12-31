package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import com.google.gson.JsonObject;
import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 10.4 step 4): a backup Android's own writer makes from Android's rows, for
 * the other clients to restore (tools/profile-backup/made_by_clients.json). The rows are those of a profile in memory
 * (InMemoryOrma): a person with texts both ways, an edit, a reaction, a "/me" line of theirs, a photo of ours pinned
 * and a text not sent; a group with a member's text, a "/me" line of ours, our text and a photo of ours whose caption
 * did not go with it, with the way of that caption (GRP-37: written with the switch on); Saved Messages with a note.
 * No call: a call's row is read back by its words in
 * the app's strings, which a unit test does not have. AndroidBackupSource lays them out and
 * BackupExport seals them, as Export profile does; the identity is the vectors' "me", since toxcore is not here.
 *
 * <p>With KHANDAQ_BACKUP_OUT set, the backup takes the writer's own cost (3 passes, 64 MiB, a random salt) and goes
 * to that path, for made_by_clients.py --add; without it, a cheap cost and nothing kept. Either way it is read back
 * by every rule of the reader.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BackupMadeByAndroidTest
{
    static final String PASSWORD = "Android 2026 backup";
    private static final LockVault.Primitives PRIMITIVES = new LockVaultTestPrimitives();
    private static final long T0 = 1765500000000L;
    private static final byte[] PHOTO = ("a photo of the garden, " + "p".repeat(5000)).getBytes(StandardCharsets.UTF_8);
    /** The photo of ours in the group, here as a file of ours is, so the backup holds it (made_by_clients.json). */
    private static final byte[] RIVER = ("a photo at the river, " + "r".repeat(3000)).getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private String bilal;
    private String group;
    private String member;
    private byte[] save;
    private final boolean sendWas = GroupCaptionFields.sendOn;

    @Before
    public void setUp() throws IOException
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final JsonObject people = ProfileRestoreTest.vectors().getAsJsonObject("people");
        bilal = people.get("bilal").getAsString();
        group = people.get("group").getAsString().toLowerCase(Locale.ROOT);
        member = people.get("member").getAsString();
        save = hex(people.getAsJsonObject("me").get("save").getAsString());
    }

    @After
    public void tearDown()
    {
        GroupCaptionFields.sendOn = sendWas;
        TrifaToxService.orma = null;
    }

    @Test
    public void aBackupAndroidMakesFromItsRowsReadsBackWhole() throws IOException
    {
        final Context context = RuntimeEnvironment.getApplication();
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): the switch on, so the way of a caption is in.
        GroupCaptionFields.sendOn = true;
        rows(context);
        final String out = System.getenv("KHANDAQ_BACKUP_OUT");
        final ByteArrayOutputStream file = new ByteArrayOutputStream();
        final boolean keep = out != null && !out.isEmpty();
        final byte[] zeros = new byte[16];
        final BackupV2.Writer writer = keep ? BackupV2.Writer.create(file, PRIMITIVES, PASSWORD)
                                            : new BackupV2.Writer(file, PRIMITIVES, PASSWORD, zeros, zeros, 1, 8);
        final BackupExport.Source source = new Made(new AndroidBackupSource(context), save);
        BackupExport.write(source, new BackupExport.Choices(true, false), writer, null);
        writer.close();
        if (keep)
        {
            try (OutputStream kept = Files.newOutputStream(new File(out).toPath()))
            {
                file.writeTo(kept);
            }
        }

        final Lines read = new Lines();
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file.toByteArray()), PRIMITIVES,
                                                          PASSWORD))
        {
            BackupContent.read(reader, read);
        }
        assertEquals("android", read.meta.get("client"));
        assertArrayEquals(save, read.identity);
        assertEquals(java.util.Arrays.asList("person", "group", "saved"), read.kinds);
        // Every row a line: five of the person's, five of the group's, the note.
        assertEquals(11, read.lines.size());
        int unsent = 0;
        int named = 0;
        int actions = 0;
        int ways = 0;
        int captionRows = 0;
        for (final Map<String, Object> line : read.lines)
        {
            unsent += "unsent".equals(line.get("state")) ? 1 : 0;
            ways += line.containsKey("captionWay") ? 1 : 0;
            captionRows += line.containsKey("captionOf") ? 1 : 0;
            // A "/me" line, a person's and a group's (PROFILE-BACKUP.md 4.7).
            actions += Boolean.TRUE.equals(line.get("action")) ? 1 : 0;
            final Object f = line.get("file");
            if (f instanceof Map && ((Map<?, ?>) f).containsKey("sha256"))
            {
                final byte[] bytes = sha256(PHOTO).equals(((Map<?, ?>) f).get("sha256")) ? PHOTO : RIVER;
                assertEquals(sha256(bytes), ((Map<?, ?>) f).get("sha256"));
                assertEquals((long) bytes.length, ((Map<?, ?>) f).get("size"));
                named++;
            }
        }
        assertEquals(1, unsent);
        assertEquals("the photo of the person and the photo of the group", 2, named);
        assertEquals(2, actions);
        assertEquals("the way of the caption of our photo", 1, ways);
        assertEquals("the row of that caption names its photo", 1, captionRows);
        assertArrayEquals(PHOTO, read.files.get(sha256(PHOTO)));
        assertArrayEquals(RIVER, read.files.get(sha256(RIVER)));
    }

    /**
     * KHANDAQ (docs/GROUP-PHOTO.md rule 31): a group with a photo, its state in the table GroupPhoto (a real SQLite
     * file) and its JPEG in the store, makes a backup that carries neither: no file, picture, header or line of it
     * holds the JPEG or its hash. A restore gets the photo again from a founder or moderator at the join.
     */
    @Test
    public void a_groups_photo_stays_out_of_a_backup() throws Exception
    {
        final java.sql.Connection saved = com.zoffcc.applications.sorm.OrmaDatabase.sqldb;
        final android.database.sqlite.SQLiteDatabase sql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
                new File(folder.getRoot(), "main.db"), null);
        try
        {
            com.zoffcc.applications.sorm.OrmaDatabase.sqldb = SqliteJdbcForTest.connection(sql, () -> {
            });
            sql.execSQL(GroupPhotoBook.SCHEMA_SQL);
            final GroupPhotoBook book = new GroupPhotoBook(GroupPhotosTest.plainFiles(),
                                                           folder.newFolder("vfs").getPath() + GroupPhotoBook.DIR);
            final byte[] jpeg = new byte[4096];
            for (int i = 0; i < jpeg.length; i++)
            {
                jpeg[i] = (byte) (i * 31 + 7);
            }
            jpeg[0] = (byte) 0xFF;
            jpeg[1] = (byte) 0xD8;
            jpeg[2] = (byte) 0xFF;
            final GroupPhotoRules.State state = GroupPhotosTest.stateOf(jpeg, T0 / 1000L);
            assertTrue(book.putJpeg(group, state, jpeg));
            assertTrue(book.put(group, state));

            final Context context = RuntimeEnvironment.getApplication();
            rows(context);
            final ByteArrayOutputStream file = new ByteArrayOutputStream();
            final byte[] zeros = new byte[16];
            final BackupV2.Writer writer = new BackupV2.Writer(file, PRIMITIVES, PASSWORD, zeros, zeros, 1, 8);
            BackupExport.write(new Made(new AndroidBackupSource(context), save), new BackupExport.Choices(true, false),
                               writer, null);
            writer.close();
            final Lines read = new Lines();
            try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file.toByteArray()),
                                                              PRIMITIVES, PASSWORD))
            {
                BackupContent.read(reader, read);
            }
            assertTrue("the group is in it", read.kinds.contains("group"));
            final String hash = state.hashHex();
            assertFalse(read.files.containsKey(sha256(jpeg)));
            for (final byte[] picture : read.pictures)
            {
                assertFalse(java.util.Arrays.equals(jpeg, picture));
            }
            for (final Map<String, Object> said : read.headers)
            {
                assertFalse(said.toString(), said.toString().toUpperCase(Locale.ROOT).contains(hash));
            }
            for (final Map<String, Object> line : read.lines)
            {
                assertFalse(line.toString(), line.toString().toUpperCase(Locale.ROOT).contains(hash));
            }
            assertTrue("the photo is still held here", book.hasJpeg(group, state));
        }
        finally
        {
            com.zoffcc.applications.sorm.OrmaDatabase.sqldb = saved;
            sql.close();
        }
    }

    /**
     * KHANDAQ (inbox #185, design/DESIGN.md "The history of an edit"): the words each edit replaced, kept in the table
     * EditHistory (a real SQLite file) for every row of the profile, stay out of a backup it makes: no line and no
     * header holds them, and the edited message's line says only when it was edited. They are words their author took
     * back; a restored message keeps its "edited" and no versions.
     */
    @Test
    public void the_words_an_edit_replaced_stay_out_of_a_backup() throws Exception
    {
        final java.sql.Connection saved = com.zoffcc.applications.sorm.OrmaDatabase.sqldb;
        final android.database.sqlite.SQLiteDatabase sql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
                new File(folder.getRoot(), "main.db"), null);
        try
        {
            com.zoffcc.applications.sorm.OrmaDatabase.sqldb = SqliteJdbcForTest.connection(sql, () -> {
            });
            for (final String one : EditHistoryBook.SCHEMA_SQL.split(";"))
            {
                sql.execSQL(one);
            }
            final String replaced = "See you at four, by the old gate";
            for (long id = 1; id <= 12; id++)
            {
                EditHistoryBook.keep(EditHistoryBook.PERSON, id, replaced, T0, true, "x");
                EditHistoryBook.keep(EditHistoryBook.GROUP, id, replaced, T0, true, "x");
            }
            final Context context = RuntimeEnvironment.getApplication();
            rows(context);
            final ByteArrayOutputStream file = new ByteArrayOutputStream();
            final byte[] zeros = new byte[16];
            final BackupV2.Writer writer = new BackupV2.Writer(file, PRIMITIVES, PASSWORD, zeros, zeros, 1, 8);
            BackupExport.write(new Made(new AndroidBackupSource(context), save), new BackupExport.Choices(true, false),
                               writer, null);
            writer.close();
            final Lines read = new Lines();
            try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file.toByteArray()),
                                                              PRIMITIVES, PASSWORD))
            {
                BackupContent.read(reader, read);
            }
            int edited = 0;
            for (final Map<String, Object> line : read.lines)
            {
                assertFalse(line.toString(), line.toString().contains("old gate"));
                edited += line.containsKey("edited") ? 1 : 0;
            }
            for (final Map<String, Object> said : read.headers)
            {
                assertFalse(said.toString(), said.toString().contains("old gate"));
            }
            assertEquals("the edit's moment goes, its words before do not", 1, edited);
            assertEquals("kept here", 1, EditHistoryBook.versions(EditHistoryBook.PERSON, 2L).size());
        }
        finally
        {
            com.zoffcc.applications.sorm.OrmaDatabase.sqldb = saved;
            sql.close();
        }
    }

    /** The rows of the profile, as Android writes them when the messages come and go. */
    private void rows(final Context context) throws IOException
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = bilal;
        friend.alias_name = "Bilal (work)";
        db.insertIntoFriendList(friend);
        Message m = text(bilal, 0, "Assalamu alaikum", T0);
        m.reactions = "[{\"e\":\"❤️\",\"p\":[\"-OWN-\"]}]";
        db.insertIntoMessage(m);
        m = text(bilal, 1, "Wa alaikum assalam, see you at five", T0 + 60_000L);
        m.edited = true;
        m.edited_timestamp = (T0 + 120_000L) / 1000L;
        m.msg_idv3_hash = "AB".repeat(32);
        db.insertIntoMessage(m);
        m = text(bilal, 0, "waves from the door", T0 + 90_000L);
        m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_ACTION.value;
        db.insertIntoMessage(m);

        final File photo = folder.newFile("garden.jpg");
        Files.write(photo.toPath(), PHOTO);
        final FileDB row = new FileDB();
        row.kind = ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_DATA.value;
        row.direction = 1;
        row.tox_public_key_string = bilal;
        row.path_name = photo.getParent() + "/";
        row.file_name = "garden.jpg";
        row.filesize = PHOTO.length;
        final Message file = text(bilal, 1, "garden.jpg", T0 + 180_000L);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.filedb_id = db.insertIntoFileDB(row);
        file.filename_fullpath = photo.getAbsolutePath();
        file.ft_id_anchor_hex = "CD".repeat(32);
        file.state = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL.value;
        final long photoId = db.insertIntoMessage(file);
        MessagePins.pin(MessagePins.prefs(context), MessagePins.directKey(bilal), photoId);

        final Message unsent = text(bilal, 1, "On my way", T0 + 400_000L);
        unsent.message_id = -1;
        unsent.read = false;
        db.insertIntoMessage(unsent);

        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);
        GroupMessage gm = groupText(0, "Today: Surah Al-Kahf", T0 + 500_000L);
        gm.tox_group_peer_pubkey = member;
        gm.tox_group_peername = "Hafsa";
        gm.message_id_tox = "0a1b2c3d";
        db.insertIntoGroupMessage(gm);
        gm = groupText(1, "nods", T0 + 530_000L);
        gm.message_id_tox = "1c2d3e4f";
        gm.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_ACTION.value;
        db.insertIntoGroupMessage(gm);
        gm = groupText(1, "I bring the dates", T0 + 560_000L);
        gm.message_id_tox = "4e5f6a7b";
        gm.sync_confirmations = 1;
        db.insertIntoGroupMessage(gm);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): a photo of ours whose caption did not go with
        // it, and the row of that caption, which names the photo's row and has no id of its own.
        final GroupMessage notGone = groupText(1, "IMG_4102.jpg", T0 + 570_000L);
        notGone.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        notGone.file_name = "IMG_4102.jpg";
        final File river = folder.newFile("IMG_4102.jpg");
        Files.write(river.toPath(), RIVER);
        notGone.filename_fullpath = river.getAbsolutePath();
        notGone.filesize = RIVER.length;
        notGone.msg_id_hash = "5A".repeat(32);
        notGone.message_id_tox = "";
        notGone.begin_caption = "";
        final long notGoneId = db.insertIntoGroupMessage(notGone);
        gm = groupText(1, "At the river", T0 + 570_001L);
        gm.message_id_tox = "";
        gm.begin_caption = Long.toString(notGoneId);
        db.insertIntoGroupMessage(gm);

        final Message note = text(FavoritesChatHelper.CHAT_ID, 1, "milk, dates", T0 + 600_000L);
        db.insertIntoMessage(note);
    }

    /**
     * KHANDAQ (MSG-24, docs/PROFILE-BACKUP.md: a file's `name` "as it came"): a member's file of a group is written by
     * the name it came with (GroupMessage.file_name_came, schema step 10254), not the one it is kept under here, taken
     * already; a restore keeps that name, which a forward sends it under, a voice note as a voice note. The file of the
     * line has the keys it had before, so a reader of before (0.2.111) reads all of it; one more key is skipped by a
     * reader (section 4: keys this version does not know are left out). A line Android wrote before, by the name kept,
     * comes back without a fault and goes under that name, as before.
     */
    @Test
    public void a_members_file_of_a_group_goes_by_the_name_it_came_with_through_a_backup() throws IOException
    {
        final String came = "voice_1A2B3C4D.file.m4a";
        final String kept = "voice_1A2B3C4D.file.m4a_OfjVgYeIe0gf5wn3syPyuHbZ9SLp96vgVwgiQhKNtc.m4a";
        final Context context = RuntimeEnvironment.getApplication();
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);
        final GroupMessage voice = groupText(0, "Voice message", T0 + 700_000L);
        voice.tox_group_peer_pubkey = member;
        voice.tox_group_peername = "Hafsa";
        voice.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        voice.file_name = kept;
        voice.file_name_came = came;
        voice.filesize = 4000;
        voice.msg_id_hash = "31".repeat(32);
        db.insertIntoGroupMessage(voice);

        final ByteArrayOutputStream file = new ByteArrayOutputStream();
        final byte[] zeros = new byte[16];
        final BackupV2.Writer writer = new BackupV2.Writer(file, PRIMITIVES, PASSWORD, zeros, zeros, 1, 8);
        BackupExport.write(new Made(new AndroidBackupSource(context), save), new BackupExport.Choices(true, false),
                           writer, null);
        writer.close();
        final Lines read = new Lines();
        try (BackupV2.Reader reader = new BackupV2.Reader(new ByteArrayInputStream(file.toByteArray()), PRIMITIVES,
                                                          PASSWORD))
        {
            BackupContent.read(reader, read);
        }
        Map<String, Object> line = null;
        for (final Map<String, Object> one : read.lines)
        {
            line = one.get("file") instanceof Map ? one : line;
        }
        assertTrue("the member's file has no line", line != null);
        final Map<?, ?> written = (Map<?, ?>) line.get("file");
        assertEquals(came, written.get("name"));
        assertEquals(java.util.Set.of("name", "size", "id"), written.keySet());

        // A restore into a profile of its own.
        final GroupMessage back = restored(context, line);
        assertEquals(came, back.file_name_came);
        assertEquals(came, FavoritesChatHelper.groupForwardName(back));
        assertTrue(AutoDownloadPreference.isVoiceNoteName(FavoritesChatHelper.groupForwardName(back)));
        assertTrue(FavoritesChatHelper.groupForwardName(back).endsWith(".file.m4a"));

        // A line as Android wrote it before: by the name kept.
        final Map<String, Object> before = new LinkedHashMap<>(line);
        final Map<String, Object> keptFile = new LinkedHashMap<>();
        keptFile.put("name", kept);
        keptFile.put("size", written.get("size"));
        keptFile.put("id", written.get("id"));
        before.put("file", keptFile);
        final GroupMessage old = restored(context, before);
        assertEquals(kept, FavoritesChatHelper.groupForwardName(old));

        // One key more, as a newer client might write: skipped, the rest read as before.
        final Map<String, Object> newer = new LinkedHashMap<>(line);
        final Map<String, Object> more = new LinkedHashMap<>();
        for (final Map.Entry<?, ?> e : written.entrySet())
        {
            more.put((String) e.getKey(), e.getValue());
        }
        more.put("cameWith", "something else.m4a");
        newer.put("file", more);
        final GroupMessage skipped = restored(context, newer);
        assertEquals(came, skipped.file_name_came);
        assertEquals(came, FavoritesChatHelper.groupForwardName(skipped));
    }

    /** The row a restore makes of {@code line} of the group, alone in a profile of its own. */
    private GroupMessage restored(final Context context, final Map<String, Object> line) throws IOException
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final AndroidBackupImport restore = new AndroidBackupImport(context);
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", group);
        restore.chat(header);
        restore.message(line);
        final List<GroupMessage> rows = db.selectFromGroupMessage().toList();
        assertEquals(1, rows.size());
        assertNull(rows.get(0).filename_fullpath);
        return rows.get(0);
    }

    private static Message text(final String chat, final int direction, final String words, final long t)
    {
        final Message m = new Message();
        m.tox_friendpubkey = chat;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = t;
        m.rcvd_timestamp = t;
        m.message_id = 1;
        m.read = true;
        m.filedb_id = -1;
        return m;
    }

    private GroupMessage groupText(final int direction, final String words, final long t)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.direction = direction;
        m.tox_group_peer_pubkey = "";
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = t;
        m.rcvd_timestamp = t;
        return m;
    }

    /** Android's source with the vectors' identity and a fixed moment, since neither toxcore nor a clock is here. */
    private static final class Made implements BackupExport.Source
    {
        private final AndroidBackupSource android;
        private final byte[] save;

        Made(final AndroidBackupSource android, final byte[] save)
        {
            this.android = android;
            this.save = save;
        }

        public String client()
        {
            return android.client();
        }

        public String app()
        {
            return android.app();
        }

        public String name()
        {
            return android.name();
        }

        public long made()
        {
            return T0 + 3_600_000L;
        }

        public byte[] identity()
        {
            return save.clone();
        }

        public List<String> blocked()
        {
            return android.blocked();
        }

        public byte[] avatar() throws IOException
        {
            return android.avatar();
        }

        public byte[] look(final boolean withPhotos) throws IOException
        {
            return android.look(withPhotos);
        }

        public Map<String, Object> chatLooks()
        {
            return android.chatLooks();
        }

        public byte[] chatPicture(final String key) throws IOException
        {
            return android.chatPicture(key);
        }

        public List<BackupExport.Chat> chats() throws IOException
        {
            return android.chats();
        }

        public File spillFolder()
        {
            return android.spillFolder();
        }
    }

    /** What the reader reads: meta, the identity, the kind of each chat, every line, every file by its hash. */
    private static final class Lines implements BackupContent.Sink
    {
        Map<String, Object> meta;
        byte[] identity;
        final List<String> kinds = new ArrayList<>();
        final List<Map<String, Object>> headers = new ArrayList<>();
        final List<byte[]> pictures = new ArrayList<>();
        final List<Map<String, Object>> lines = new ArrayList<>();
        final Map<String, byte[]> files = new LinkedHashMap<>();
        private ByteArrayOutputStream bytes;

        public void meta(final Map<String, Object> value)
        {
            meta = value;
        }

        public void identity(final byte[] value)
        {
            identity = value.clone();
        }

        public void profile(final List<String> blocked)
        {
        }

        public void avatar(final byte[] picture, final String kind)
        {
            pictures.add(picture.clone());
        }

        public void appearance(final KqExchange.Read read, final byte[] file)
        {
        }

        public void chatLooks(final Map<String, Object> entries)
        {
        }

        public void chatPicture(final String key, final byte[] jpeg)
        {
            pictures.add(jpeg.clone());
        }

        public void chat(final Map<String, Object> header)
        {
            kinds.add((String) header.get("chat"));
            headers.add(header);
        }

        public void message(final Map<String, Object> line)
        {
            lines.add(line);
        }

        public void chatEnd(final int skipped)
        {
        }

        public OutputStream file(final String sha256)
        {
            bytes = new ByteArrayOutputStream();
            return bytes;
        }

        public void fileEnd(final String sha256, final long size)
        {
            files.put(sha256, bytes.toByteArray());
        }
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

    private static String sha256(final byte[] data)
    {
        try
        {
            final StringBuilder out = new StringBuilder();
            for (final byte b : MessageDigest.getInstance("SHA-256").digest(data))
            {
                out.append(String.format(Locale.ROOT, "%02X", b & 0xff));
            }
            return out.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new AssertionError(e);
        }
    }
}
