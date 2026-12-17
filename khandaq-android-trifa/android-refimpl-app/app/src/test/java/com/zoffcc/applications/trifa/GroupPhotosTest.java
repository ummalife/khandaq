package com.zoffcc.applications.trifa;

import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/GROUP-PHOTO.md): a group's photo on a device (GroupPhotos) over the store of the app
 * (GroupPhotoBook: the table on a real SQLite file, the JPEGs in a folder), with toxcore, the clock and the thread
 * played here: a change taken with its JPEG and its line, the asks for a JPEG missing one at a time, three at most,
 * the answers and their pace, what a peer that joins gets and when, the 20 a day, a JPEG the device cannot decode,
 * our own change and its 30 s, who may change it, the photo gone with its group, and the picture of the ladder.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GroupPhotosTest
{
    static final String GROUP = "ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12";
    static final long NUMBER = 7L;
    static final long NOW_MS = 1_765_843_200_000L;
    static final String SELF = "2222222222222222222222222222222222222222222222222222222222222222";
    static final String FOUNDER = "1111111111111111111111111111111111111111111111111111111111111111";
    static final String MODERATOR = "3333333333333333333333333333333333333333333333333333333333333333";
    static final String MODERATOR_2 = "4444444444444444444444444444444444444444444444444444444444444444";
    static final String MODERATOR_3 = "5555555555555555555555555555555555555555555555555555555555555555";
    static final String USER = "6666666666666666666666666666666666666666666666666666666666666666";
    static final String OBSERVER = "7777777777777777777777777777777777777777777777777777777777777777";
    private static final String VECTORS = "../../../tools/groups/group_photo_vectors.json";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private Toxless tox;
    private GroupPhotoBook book;
    private GroupPhotos photos;
    private byte[] square;
    private byte[] wide;

    @Before
    public void setUp() throws IOException
    {
        savedConnection = OrmaDatabase.sqldb;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        db.execSQL(GroupPhotoBook.SCHEMA_SQL);
        book = new GroupPhotoBook(plainFiles(), new File(folder.getRoot(), "vfs").getPath() + GroupPhotoBook.DIR);
        tox = new Toxless();
        photos = new GroupPhotos(tox, book);
        GroupPhotos.use(photos);
        final JsonObject pictures = JsonParser.parseString(
                new String(Files.readAllBytes(new File(VECTORS).toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("pictures");
        square = GroupPhotoVectorsTest.unhex(pictures.get("square").getAsString());
        wide = GroupPhotoVectorsTest.unhex(pictures.get("wide").getAsString());
    }

    @After
    public void tearDown()
    {
        GroupPhotos.use(null);
        OrmaDatabase.sqldb = savedConnection;
        db.close();
    }

    // ---- what comes ----

    @Test
    public void a_founders_change_is_held_with_its_photo_and_says_its_line()
    {
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        final GroupPhotoRules.State state = stateOf(square, nowS());
        receive(1, GroupPhotoRules.statePacket(true, state));
        assertEquals(state, book.state(GROUP));
        assertNull("initials until its JPEG comes", GroupPhotos.photo(GROUP));
        assertEquals(Arrays.asList("line 1 changed"), tox.lines);
        assertTrue("no ask: its JPEG is on its way", tox.sent.isEmpty());

        receive(1, GroupPhotoRules.photoPacket(state.hash(), square));
        assertTrue(book.hasJpeg(GROUP, state));
        final ChatBubbleUiHelper.AvatarMeta meta = GroupPhotos.photo(GROUP);
        assertNotNull(meta);
        assertTrue(new File(meta.path + "/" + meta.filename).isFile());
        assertEquals(state.setAt, meta.updateTs);
        assertEquals(GROUP + "@" + meta.filename, GroupPhotos.photoKey(GROUP, meta));
        assertEquals(2, tox.changed.size());
        tox.advance(60_000L);
        assertTrue("nothing asked after it", tox.sent.isEmpty());
    }

    @Test
    public void a_change_whose_photo_does_not_come_asks_its_sender_after_10_s()
    {
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        final GroupPhotoRules.State state = stateOf(square, nowS());
        receive(1, GroupPhotoRules.statePacket(true, state));
        tox.advance(9_999L);
        assertTrue(tox.sent.isEmpty());
        tox.advance(1L);
        assertEquals(Arrays.asList("to 1 ask"), tox.sentNames());
        assertArrayEquals(GroupPhotoRules.askPacket(state.hash()), tox.sent.get(0).packet);
    }

    @Test
    public void the_senders_of_a_state_are_asked_one_at_a_time_three_at_most()
    {
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.peer(2, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(3, MODERATOR_2, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(4, MODERATOR_3, GroupPhotoRules.ROLE_MODERATOR);
        final GroupPhotoRules.State state = stateOf(square, nowS() - 3600L);
        final byte[] packet = GroupPhotoRules.statePacket(false, state);
        receive(1, packet);
        receive(2, packet);
        receive(3, packet);
        receive(4, packet);
        assertEquals("the first sender at once, and only it", Arrays.asList("to 1 ask"), tox.sentNames());
        // "I do not hold it": the next at once.
        receive(1, GroupPhotoRules.photoPacket(state.hash(), null));
        assertEquals(Arrays.asList("to 1 ask", "to 2 ask"), tox.sentNames());
        // No answer in 10 s: the next.
        tox.advance(10_000L);
        assertEquals(Arrays.asList("to 1 ask", "to 2 ask", "to 3 ask"), tox.sentNames());
        tox.advance(60_000L);
        assertEquals("three at most", 3, tox.sent.size());
        // A newer state ends those asks and begins its own.
        final GroupPhotoRules.State newer = stateOf(wide, nowS());
        receive(4, GroupPhotoRules.statePacket(false, newer));
        assertEquals("to 4 ask", tox.sentNames().get(3));
        receive(4, GroupPhotoRules.photoPacket(newer.hash(), wide));
        assertTrue(book.hasJpeg(GROUP, newer));
    }

    @Test
    public void a_sender_gone_is_passed_over_and_an_observer_never_asks()
    {
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.peer(2, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        final GroupPhotoRules.State state = stateOf(square, nowS() - 60L);
        receive(1, GroupPhotoRules.statePacket(false, state));
        receive(2, GroupPhotoRules.statePacket(false, state));
        tox.gone(2);
        receive(1, GroupPhotoRules.photoPacket(state.hash(), null));
        assertEquals(Arrays.asList("to 1 ask"), tox.sentNames());

        final GroupPhotos fresh = new GroupPhotos(tox, book);
        GroupPhotos.use(fresh);
        tox.sent.clear();
        tox.selfRole = GroupPhotoRules.ROLE_OBSERVER;
        receive(1, GroupPhotoRules.statePacket(false, state));
        assertTrue(tox.sent.isEmpty());
    }

    @Test
    public void a_state_from_a_user_an_observer_or_for_khandaq_community_is_not_taken()
    {
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        tox.peer(6, OBSERVER, GroupPhotoRules.ROLE_OBSERVER);
        final byte[] packet = GroupPhotoRules.statePacket(true, stateOf(square, nowS()));
        receive(5, packet);
        receive(6, packet);
        assertNull(book.state(GROUP));
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.groupId = KhandaqCommunity.CHAT_ID.toLowerCase();
        receive(1, packet);
        assertNull(book.state(KhandaqCommunity.CHAT_ID));
        assertTrue(tox.lines.isEmpty() && tox.sent.isEmpty() && tox.changed.isEmpty());
    }

    @Test
    public void a_newer_state_takes_the_old_photo_away_at_once_and_a_removal_says_its_line()
    {
        final GroupPhotoRules.State old = hold(square, nowS() - 7200L);
        final File oldFile = new File(book.folder(GROUP) + GroupPhotoBook.fileName(old));
        assertTrue(oldFile.isFile());
        tox.peer(2, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(2, GroupPhotoRules.statePacket(true, stateOf(wide, nowS())));
        assertFalse("the old picture is not shown on", oldFile.exists());
        assertNull(GroupPhotos.photo(GROUP));

        receive(2, GroupPhotoRules.statePacket(true, GroupPhotoRules.State.removed(nowS() + 1)));
        assertFalse(book.state(GROUP).hasPhoto());
        assertFalse(new File(book.folder(GROUP)).exists());
        assertEquals(Arrays.asList("line 2 changed", "line 2 removed"), tox.lines);
        // A state that only catches up (no bit 0) adds no line, nor an older one.
        receive(2, GroupPhotoRules.statePacket(false, GroupPhotoRules.State.removed(nowS() + 2)));
        receive(2, GroupPhotoRules.statePacket(true, stateOf(square, nowS() - 10L)));
        assertEquals(2, tox.lines.size());
    }

    // ---- answers ----

    @Test
    public void a_member_asked_answers_with_the_photo_once_a_minute_a_member()
    {
        final GroupPhotoRules.State state = hold(square, nowS() - 60L);
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        receive(5, GroupPhotoRules.askPacket(state.hash()));
        assertEquals(Arrays.asList("to 5 photo"), tox.sentNames());
        assertArrayEquals(GroupPhotoRules.photoPacket(state.hash(), square), tox.sent.get(0).packet);
        receive(5, GroupPhotoRules.askPacket(state.hash()));
        assertEquals("the same member within 60 s: no answer", 1, tox.sent.size());
        receive(1, GroupPhotoRules.askPacket(stateOf(wide, 1L).hash()));
        assertEquals(Arrays.asList("to 5 photo", "to 1 notHeld"), tox.sentNames());
        assertArrayEquals(GroupPhotoRules.photoPacket(stateOf(wide, 1L).hash(), null), tox.sent.get(1).packet);
        tox.advance(60_000L);
        receive(5, GroupPhotoRules.askPacket(state.hash()));
        assertEquals(3, tox.sent.size());
    }

    @Test
    public void an_observer_answers_nothing()
    {
        final GroupPhotoRules.State state = hold(square, nowS() - 60L);
        tox.selfRole = GroupPhotoRules.ROLE_OBSERVER;
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        receive(5, GroupPhotoRules.askPacket(state.hash()));
        assertTrue(tox.sent.isEmpty());
    }

    // ---- a peer that joins ----

    @Test
    public void a_peer_that_joins_gets_the_state_after_5_to_11_s_and_an_observer_the_photo_from_the_lowest_key()
    {
        final GroupPhotoRules.State state = hold(square, nowS() - 60L);
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        tox.randomValue = 6_000;
        photos.peerJoined(NUMBER, 5);
        tox.advance(10_999L);
        assertTrue(tox.sent.isEmpty());
        tox.advance(1L);
        assertEquals(Arrays.asList("to 5 state"), tox.sentNames());
        assertArrayEquals(GroupPhotoRules.statePacket(false, state), tox.sent.get(0).packet);

        tox.peer(6, OBSERVER, GroupPhotoRules.ROLE_OBSERVER);
        tox.peer(4, MODERATOR_2, GroupPhotoRules.ROLE_MODERATOR);
        tox.randomValue = 0;
        photos.peerJoined(NUMBER, 6);
        tox.advance(5_000L);
        assertEquals("our key is the lowest of the managers online", Arrays.asList("to 5 state", "to 6 state",
                                                                                     "to 6 photo"), tox.sentNames());
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        photos.peerJoined(NUMBER, 6);
        tox.advance(5_000L);
        assertEquals("the founder's key is lower: the state alone", "to 6 state", tox.sentNames().get(3));
        assertEquals(4, tox.sent.size());
    }

    @Test
    public void a_user_or_a_device_without_a_state_sends_a_peer_that_joins_nothing()
    {
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        photos.peerJoined(NUMBER, 5);
        tox.advance(20_000L);
        hold(square, nowS() - 60L);
        tox.selfRole = GroupPhotoRules.ROLE_USER;
        photos.peerJoined(NUMBER, 5);
        tox.advance(20_000L);
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        photos.peerJoined(NUMBER, 5);
        tox.gone(5);
        tox.advance(20_000L);
        assertTrue(tox.sent.isEmpty());
    }

    // ---- the 20 a day, and a JPEG that does not decode ----

    @Test
    public void twenty_photos_a_day_a_group_and_the_next_waits_for_the_day()
    {
        tox.peer(2, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        final byte[][] jpegs = {square, wide};
        for (int i = 0; i < GroupPhotoRules.TAKES_PER_DAY; i++)
        {
            final GroupPhotoRules.State s = stateOf(jpegs[i % 2], nowS() + 1);
            receive(2, GroupPhotoRules.statePacket(true, s));
            receive(2, GroupPhotoRules.photoPacket(s.hash(), jpegs[i % 2]));
            assertTrue("photo " + i, book.hasJpeg(GROUP, s));
            tox.advance(60_000L);
        }
        tox.sent.clear();
        final GroupPhotoRules.State last = stateOf(square, nowS() + 1);
        receive(2, GroupPhotoRules.statePacket(true, last));
        receive(2, GroupPhotoRules.photoPacket(last.hash(), square));
        assertFalse("the 21st waits", book.hasJpeg(GROUP, last));
        tox.advance(GroupPhotoRules.DAY_SECONDS * 1000L - 20 * 60_000L - 1L);
        assertTrue("nothing asked while the 20 are spent", tox.sent.isEmpty());
        tox.advance(1_000L);
        assertEquals(Arrays.asList("to 2 ask"), tox.sentNames());
        receive(2, GroupPhotoRules.photoPacket(last.hash(), square));
        assertTrue(book.hasJpeg(GROUP, last));
    }

    @Test
    public void a_photo_the_device_cannot_decode_is_not_kept_nor_asked_for_again()
    {
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.decodes = false;
        final GroupPhotoRules.State state = stateOf(square, nowS() - 60L);
        receive(1, GroupPhotoRules.statePacket(false, state));
        receive(1, GroupPhotoRules.photoPacket(state.hash(), square));
        assertFalse(book.hasJpeg(GROUP, state));
        assertEquals(state, book.state(GROUP));
        tox.peer(2, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(2, GroupPhotoRules.statePacket(false, state));
        tox.advance(60_000L);
        assertEquals(Arrays.asList("to 1 ask"), tox.sentNames());
    }

    // ---- our own change ----

    @Test
    public void our_change_is_held_at_once_says_its_line_and_goes_to_the_group_once_in_30_s()
    {
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        assertEquals(GroupPhotos.Result.DONE, GroupPhotos.set(GROUP, picture(800, 600, true)));
        final GroupPhotoRules.State first = book.state(GROUP);
        assertEquals(nowS(), first.setAt);
        final byte[] jpeg = book.jpeg(GROUP, first);
        assertNotNull(jpeg);
        assertArrayEquals(new int[]{512, 512}, GroupPhotoRules.jpegSides(jpeg));
        assertEquals(Arrays.asList("group state change", "group photo"), tox.sentNames());
        assertArrayEquals(GroupPhotoRules.statePacket(true, first), tox.sent.get(0).packet);
        assertArrayEquals(GroupPhotoRules.photoPacket(first.hash(), jpeg), tox.sent.get(1).packet);
        assertEquals(Arrays.asList("line -1 changed"), tox.lines);

        tox.advance(1_000L);
        assertEquals(GroupPhotos.Result.DONE, GroupPhotos.set(GROUP, picture(300, 300, true)));
        assertEquals(GroupPhotos.Result.DONE, GroupPhotos.remove(GROUP));
        final GroupPhotoRules.State removed = book.state(GROUP);
        assertFalse(removed.hasPhoto());
        assertTrue("newer than the one before on the same clock", removed.setAt > first.setAt);
        assertEquals(2, tox.sent.size());
        tox.advance(28_999L);
        assertEquals(2, tox.sent.size());
        tox.advance(1L);
        assertEquals("the last one alone", Arrays.asList("group state change", "group photo", "group state change"),
                     tox.sentNames());
        assertArrayEquals(GroupPhotoRules.statePacket(true, removed), tox.sent.get(2).packet);
        assertEquals(Arrays.asList("line -1 changed", "line -1 changed", "line -1 removed"), tox.lines);
    }

    @Test
    public void only_a_founder_or_moderator_of_a_connected_group_changes_it()
    {
        final Bitmap picture = picture(200, 200, false);
        tox.selfRole = GroupPhotoRules.ROLE_USER;
        assertEquals(GroupPhotos.Result.NOT_ALLOWED, GroupPhotos.set(GROUP, picture));
        assertFalse(GroupPhotos.canEdit(GROUP));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.connected = false;
        assertEquals(GroupPhotos.Result.NOT_CONNECTED, GroupPhotos.remove(GROUP));
        assertFalse(GroupPhotos.canEdit(GROUP));
        tox.connected = true;
        assertTrue(GroupPhotos.canEdit(GROUP));
        assertEquals(GroupPhotos.Result.TOO_SMALL, GroupPhotos.set(GROUP, picture(63, 400, false)));
        tox.groupId = KhandaqCommunity.CHAT_ID.toLowerCase();
        assertFalse(GroupPhotos.canEdit(KhandaqCommunity.CHAT_ID));
        assertEquals(GroupPhotos.Result.NOT_ALLOWED, GroupPhotos.set(KhandaqCommunity.CHAT_ID, picture));
        assertNull(book.state(GROUP));
        assertTrue(tox.sent.isEmpty() && tox.lines.isEmpty());
    }

    @Test
    public void a_picture_is_kept_at_the_first_step_of_the_ladder_that_fits()
    {
        final List<Integer> steps = new ArrayList<>();
        for (final Bitmap picture : new Bitmap[]{picture(700, 500, true), noisy(900, 700, 24), noisy(1024, 1024, 128)})
        {
            final int side = Math.min(picture.getWidth(), picture.getHeight());
            final int[] sizes = new int[GroupPhotoRules.LADDER.length];
            for (int i = 0; i < sizes.length; i++)
            {
                sizes[i] = jpegSize(picture, Math.min(GroupPhotoRules.LADDER[i][0], side),
                                    GroupPhotoRules.LADDER[i][1]);
            }
            final int step = GroupPhotoRules.ladder(sizes);
            steps.add(step);
            final byte[] jpeg = GroupPhotos.encode(picture);
            if (step < 0)
            {
                assertNull(Arrays.toString(sizes), jpeg);
                continue;
            }
            assertNotNull(Arrays.toString(sizes), jpeg);
            assertEquals(Arrays.toString(sizes), sizes[step], jpeg.length);
            final int kept = Math.min(GroupPhotoRules.LADDER[step][0], side);
            assertArrayEquals(new int[]{kept, kept}, GroupPhotoRules.jpegSides(jpeg));
            final Bitmap back = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            assertFalse("a JPEG keeps no alpha", back.hasAlpha());
        }
        // A plain picture fits the first step, a noisy one a later step (none fitting is the ladder vectors' case).
        assertEquals("the first step: " + steps, 0, (int) steps.get(0));
        assertTrue("a later step: " + steps, steps.get(1) > 0 && steps.get(2) > steps.get(1));
    }

    // ---- gone ----

    @Test
    public void the_photo_goes_with_its_group_and_with_every_group()
    {
        final GroupPhotoRules.State state = hold(square, nowS() - 60L);
        final String other = "cd" + GROUP.substring(2);
        assertTrue(book.putJpeg(other, state, square));
        assertTrue(book.put(other, state));
        GroupPhotos.groupGone(GROUP.toUpperCase());
        assertNull(book.state(GROUP));
        assertFalse(new File(book.folder(GROUP)).exists());
        assertNull(GroupPhotos.photo(GROUP));
        assertTrue("another group keeps its own", book.hasJpeg(other, state));
        GroupPhotos.everythingGone();
        assertNull(book.state(other));
        assertFalse(new File(book.folder(other)).exists());
    }

    @Test
    public void a_group_left_with_its_history_keeps_its_photo_without_a_control()
    {
        hold(square, nowS() - 60L);
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        tox.groupId = "ff" + GROUP.substring(2);
        assertNotNull("rule 4: the photo it had", GroupPhotos.photo(GROUP));
        assertFalse(GroupPhotos.canEdit(GROUP));
        assertEquals(GroupPhotos.Result.NOT_CONNECTED, GroupPhotos.remove(GROUP));
        assertNotNull(GroupPhotos.photo(GROUP));
    }

    // ---- the store ----

    @Test
    public void the_store_keeps_one_state_a_group_and_gives_a_jpeg_only_whole()
    {
        db.execSQL(GroupPhotoBook.SCHEMA_SQL);
        final GroupPhotoRules.State first = hold(square, 100L);
        final GroupPhotoRules.State second = stateOf(wide, 200L);
        assertFalse("bytes of another picture", book.putJpeg(GROUP, second, square));
        assertFalse("a state of no photo has no JPEG", book.putJpeg(GROUP, GroupPhotoRules.State.removed(5L), square));
        assertTrue(book.putJpeg(GROUP, second, wide));
        assertTrue("its JPEG waits for its state", book.hasJpeg(GROUP, first));
        assertTrue(book.put(GROUP, second));
        assertFalse(book.hasJpeg(GROUP, first));
        assertEquals(second, book.state(GROUP.toUpperCase()));
        assertEquals(1, AppSchemaForTest.number(db, "SELECT count(*) FROM " + GroupPhotoBook.TABLE));
        final String[] names = new File(book.folder(GROUP)).list();
        assertEquals(Arrays.asList(GroupPhotoBook.fileName(second)), Arrays.asList(names));
        assertArrayEquals(wide, book.jpeg(GROUP, second));
        // A JPEG changed in the store is not given on.
        final byte[] changed = wide.clone();
        changed[changed.length - 3] ^= 0x01;
        try (OutputStream out = new FileOutputStream(book.folder(GROUP) + GroupPhotoBook.fileName(second)))
        {
            out.write(changed);
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
        assertNull(book.jpeg(GROUP, second));
        db.execSQL("UPDATE " + GroupPhotoBook.TABLE + " SET hash = 'AB'");
        assertNull("a row that is not a state is none", book.state(GROUP));
    }

    @Test
    public void the_store_takes_a_chat_id_alone_and_touches_no_other_path() throws IOException
    {
        final String root = new File(folder.getRoot(), "vfs").getPath() + GroupPhotoBook.DIR;
        assertEquals(GROUP, GroupPhotoBook.id(GROUP.toUpperCase(Locale.ROOT)));
        assertEquals(root + GROUP + "/", book.folder(GROUP.toUpperCase(Locale.ROOT)));
        final GroupPhotoRules.State state = stateOf(square, 100L);
        final GroupPhotoRules.State other = stateOf(wide, 200L);
        final String[] refused = {"../x", "", GROUP.substring(1), GROUP + "a", "zz" + GROUP.substring(2),
                                  "../" + GROUP.substring(3), GROUP.substring(0, 60) + "/../",
                                  "\u0663" + GROUP.substring(1), GROUP.substring(0, 63) + "g"};
        // What each would reach were it taken: a row under its name, and its JPEG where its folder would be. That
        // place is its path with every ".." folded by its text (Path.normalize), as Windows folds it: POSIX resolves
        // "a/../b" through a, so "groupphoto/../x" (#1770) and "groupphoto/<60 hex>/../" could not be written there
        // while groupphoto or <60 hex> did not exist, and the test was red on a Mac and Linux alone.
        for (final String id : refused)
        {
            final String lower = id.toLowerCase(Locale.ROOT);
            db.execSQL("INSERT INTO " + GroupPhotoBook.TABLE + " VALUES (?, ?, ?, ?)",
                       new Object[]{lower, state.setAt, state.size, state.hashHex()});
            final Path jpeg = new File(root + lower + "/" + GroupPhotoBook.fileName(state)).toPath().normalize();
            Files.createDirectories(jpeg.getParent());
            Files.write(jpeg, square);
        }
        final Map<String, Long> tree = tree(folder.getRoot());
        final long rows = AppSchemaForTest.number(db, "SELECT count(*) FROM " + GroupPhotoBook.TABLE);
        assertEquals(refused.length, rows);

        assertNull(GroupPhotoBook.id(null));
        for (final String id : refused)
        {
            assertNull(id, book.state(id));
            assertFalse(id, book.hasJpeg(id, state));
            assertNull(id, book.jpeg(id, state));
            assertFalse(id, book.put(id, other));
            assertFalse(id, book.putJpeg(id, other, wide));
            book.dropJpeg(id, state);
            book.forget(id);
            assertNull(id, GroupPhotos.photo(id));
            assertNull(id, GroupPhotos.photoKey(id, new ChatBubbleUiHelper.AvatarMeta(true, root, "x.jpg", 1L)));
            assertFalse(id, GroupPhotos.canEdit(id));
            assertEquals(id, GroupPhotos.Result.NOT_ALLOWED, GroupPhotos.set(id, picture(300, 300, true)));
            assertEquals(id, GroupPhotos.Result.NOT_ALLOWED, GroupPhotos.remove(id));
            GroupPhotos.groupGone(id);
            assertNull(id, GroupPhotos.largeIcon(id, 64));
            assertNull(id, GroupPhotoBook.id(id));
            assertNull(id, book.folder(id));
        }
        // A group toxcore names so: nothing of it is taken or answered.
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.groupId = "../x";
        receive(1, GroupPhotoRules.statePacket(true, other));
        receive(1, GroupPhotoRules.photoPacket(other.hash(), wide));
        receive(1, GroupPhotoRules.askPacket(state.hash()));
        GroupPhotos.onPeerJoined(NUMBER, 1);
        tox.advance(60_000L);
        assertTrue(tox.sent.isEmpty());
        assertTrue(tox.lines.isEmpty());

        assertEquals("nothing made, written or deleted", tree, tree(folder.getRoot()));
        assertEquals(rows, AppSchemaForTest.number(db, "SELECT count(*) FROM " + GroupPhotoBook.TABLE));
        assertEquals(0L, AppSchemaForTest.number(db, "SELECT count(*) FROM " + GroupPhotoBook.TABLE
                                                     + " WHERE set_at <> ?", String.valueOf(state.setAt)));
    }

    /** Every file and folder under a folder, the database's own files aside, with the size of each file. */
    private static Map<String, Long> tree(final File top) throws IOException
    {
        final Map<String, Long> all = new java.util.TreeMap<>();
        try (java.util.stream.Stream<java.nio.file.Path> walk = Files.walk(top.toPath()))
        {
            walk.forEach(path -> {
                final String name = top.toPath().relativize(path).toString();
                if (!name.startsWith("main.db"))
                {
                    all.put(name, path.toFile().isDirectory() ? -1L : path.toFile().length());
                }
            });
        }
        return all;
    }

    // ---- helpers ----

    private long nowS()
    {
        return tox.now / 1000L;
    }

    private void receive(final long peerId, final byte[] packet)
    {
        assertTrue(GroupPhotos.isOurs(packet, packet.length));
        GroupPhotos.onPacket(NUMBER, peerId, packet, packet.length);
    }

    static GroupPhotoRules.State stateOf(final byte[] jpeg, final long setAt)
    {
        return new GroupPhotoRules.State(setAt, jpeg.length, GroupPhotoRules.sha256(jpeg));
    }

    private GroupPhotoRules.State hold(final byte[] jpeg, final long setAt)
    {
        final GroupPhotoRules.State state = stateOf(jpeg, setAt);
        assertTrue(book.putJpeg(GROUP, state, jpeg));
        assertTrue(book.put(GROUP, state));
        return state;
    }

    /** A picture of noise, which JPEG keeps large, or of one colour; with alpha when asked. */
    static Bitmap picture(final int w, final int h, final boolean plain)
    {
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (plain)
        {
            b.eraseColor(Color.argb(128, 20, 120, 60));
            return b;
        }
        final Random random = new Random(7);
        final int[] pixels = new int[w * h];
        for (int i = 0; i < pixels.length; i++)
        {
            pixels[i] = 0xFF000000 | random.nextInt(0x1000000);
        }
        b.setPixels(pixels, 0, w, 0, 0, w, h);
        final Canvas c = new Canvas(b);
        c.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 4f, new Paint());
        return b;
    }

    /** A grey picture with noise of an amplitude on it: the more, the larger its JPEG. */
    static Bitmap noisy(final int w, final int h, final int amplitude)
    {
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        final Random random = new Random(11);
        final int[] pixels = new int[w * h];
        for (int i = 0; i < pixels.length; i++)
        {
            final int r = Math.max(0, Math.min(255, 128 + random.nextInt(2 * amplitude + 1) - amplitude));
            final int g = Math.max(0, Math.min(255, 128 + random.nextInt(2 * amplitude + 1) - amplitude));
            final int bl = Math.max(0, Math.min(255, 128 + random.nextInt(2 * amplitude + 1) - amplitude));
            pixels[i] = Color.rgb(r, g, bl);
        }
        b.setPixels(pixels, 0, w, 0, 0, w, h);
        return b;
    }

    /** The bytes of a picture's JPEG at a side and a quality, as a step of the ladder makes it. */
    private static int jpegSize(final Bitmap picture, final int side, final int quality)
    {
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        GroupPhotos.square(picture, side, true).compress(Bitmap.CompressFormat.JPEG, quality, out);
        return out.size();
    }

    /** The files of the store in a plain folder, as the encrypted store has them. */
    static GroupPhotoBook.Files plainFiles()
    {
        return new GroupPhotoBook.Files()
        {
            @Override
            public OutputStream create(final String path) throws IOException
            {
                return new FileOutputStream(path);
            }

            @Override
            public InputStream open(final String path) throws IOException
            {
                return new FileInputStream(path);
            }

            @Override
            public long length(final String path)
            {
                final File f = new File(path);
                return f.isFile() ? f.length() : -1L;
            }

            @Override
            public boolean rename(final String from, final String to)
            {
                return new File(from).renameTo(new File(to));
            }

            @Override
            public boolean delete(final String path)
            {
                return new File(path).delete();
            }

            @Override
            public boolean mkdirs(final String dir)
            {
                final File f = new File(dir);
                return f.isDirectory() || f.mkdirs();
            }

            @Override
            public String[] list(final String dir)
            {
                final String[] names = new File(dir).list();
                return names == null ? new String[0] : names;
            }
        };
    }

    /** toxcore, the clock and the photo thread of a test: one group, its peers by number. */
    static final class Toxless implements GroupPhotos.Platform
    {
        static final class Sent
        {
            final String to;
            final byte[] packet;

            Sent(final String to, final byte[] packet)
            {
                this.to = to;
                this.packet = packet;
            }

            String name()
            {
                final int id = packet[7] & 0xFF;
                if (id == GroupPhotoRules.PKT_STATE)
                {
                    return to + ((packet[8] & GroupPhotoRules.FLAG_CHANGE) != 0 ? " state change" : " state");
                }
                if (id == GroupPhotoRules.PKT_ASK)
                {
                    return to + " ask";
                }
                return to + (packet.length > GroupPhotoRules.PHOTO_HEAD ? " photo" : " notHeld");
            }
        }

        private static final class Task
        {
            final long at;
            final Runnable run;
            boolean cancelled;

            Task(final long at, final Runnable run)
            {
                this.at = at;
                this.run = run;
            }
        }

        long now = NOW_MS;
        String groupId = GROUP;
        boolean connected = true;
        int selfRole = GroupPhotoRules.ROLE_USER;
        boolean decodes = true;
        int randomValue;
        final Map<Long, String> keys = new HashMap<>();
        final Map<Long, Integer> roles = new HashMap<>();
        final List<Sent> sent = new ArrayList<>();
        final List<String> lines = new ArrayList<>();
        final List<String> changed = new ArrayList<>();
        private final List<Task> tasks = new ArrayList<>();

        void peer(final long id, final String key, final int role)
        {
            keys.put(id, key);
            roles.put(id, role);
        }

        void gone(final long id)
        {
            keys.remove(id);
            roles.remove(id);
        }

        List<String> sentNames()
        {
            final List<String> names = new ArrayList<>();
            for (final Sent s : sent)
            {
                names.add(s.name());
            }
            return names;
        }

        /** The clock goes on, and what was due runs, in order. */
        void advance(final long ms)
        {
            final long end = now + ms;
            while (true)
            {
                Task next = null;
                for (final Task t : tasks)
                {
                    if (!t.cancelled && t.at <= end && (next == null || t.at < next.at))
                    {
                        next = t;
                    }
                }
                if (next == null)
                {
                    break;
                }
                tasks.remove(next);
                now = Math.max(now, next.at);
                next.run.run();
            }
            now = end;
        }

        @Override
        public long nowMs()
        {
            return now;
        }

        @Override
        public int random(final int bound)
        {
            return Math.min(randomValue, bound - 1);
        }

        @Override
        public void run(final Runnable task)
        {
            task.run();
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            final Task t = new Task(now + delayMs, task);
            tasks.add(t);
            return () -> t.cancelled = true;
        }

        @Override
        public <T> T call(final Callable<T> task) throws Exception
        {
            return task.call();
        }

        @Override
        public long groupNumber(final String id)
        {
            return groupId.equalsIgnoreCase(id) ? NUMBER : -1L;
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return groupNumber == NUMBER ? groupId : null;
        }

        @Override
        public boolean connected(final long groupNumber)
        {
            return connected;
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            return selfRole;
        }

        @Override
        public String selfKey(final long groupNumber)
        {
            return SELF.toLowerCase();
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            final Integer role = roles.get(peerId);
            return role == null ? -1 : role;
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            return keys.get(peerId);
        }

        @Override
        public long peerId(final String id, final String peerKey)
        {
            for (final Map.Entry<Long, String> e : keys.entrySet())
            {
                if (e.getValue().equalsIgnoreCase(peerKey))
                {
                    return e.getKey();
                }
            }
            return -2L;
        }

        @Override
        public long[] peers(final long groupNumber)
        {
            final long[] out = new long[keys.size()];
            int i = 0;
            for (final Long id : keys.keySet())
            {
                out[i++] = id;
            }
            return out;
        }

        @Override
        public boolean sendGroup(final long groupNumber, final byte[] packet)
        {
            sent.add(new Sent("group", packet));
            return true;
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            sent.add(new Sent("to " + peerId, packet));
            return true;
        }

        @Override
        public boolean decodes(final byte[] jpeg)
        {
            return decodes;
        }

        @Override
        public void line(final String id, final long groupNumber, final long peerId, final boolean removed)
        {
            lines.add("line " + peerId + (removed ? " removed" : " changed"));
        }

        @Override
        public void changed(final String id)
        {
            changed.add(id);
        }
    }
}
