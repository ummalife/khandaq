package com.zoffcc.applications.trifa;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the tail of a BEGIN of v1 against the vectors every
 * client runs (beginTail, beginTailWrite, posterChecks, beginTailRead), the poster of a picture and the tail of a photo
 * of ours made on this device, and where the sender and the receiver take them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BeginTailTest
{
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static JsonObject vectors;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void load() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                    StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @After
    public void forget()
    {
        BeginTail.forgetAll();
    }

    private static byte[] hex(final JsonElement value)
    {
        final String text = value.getAsString();
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static LargeFileRules.TheirFileKind kindOf(final String name)
    {
        return "photo".equals(name) ? LargeFileRules.TheirFileKind.PHOTO
               : "video".equals(name) ? LargeFileRules.TheirFileKind.VIDEO : LargeFileRules.TheirFileKind.FILE;
    }

    @Test
    public void a_tail_is_written_byte_for_byte()
    {
        final JsonObject begin = vectors.getAsJsonObject("beginTail");
        final byte[] poster = hex(begin.get("posterHex"));
        final byte[] tail = BeginTail.write(kindOf(begin.get("kind").getAsString()), begin.get("width").getAsInt(),
                                            begin.get("height").getAsInt(), begin.get("durationMs").getAsLong(),
                                            poster);
        assertArrayEquals(hex(begin.get("expectTailHex")), tail);
        final byte[] whole = hex(begin.get("expectHex"));
        assertEquals(begin.get("expectLength").getAsInt(), whole.length);
        final BeginTail.Tail read = BeginTail.of(whole, whole.length);
        assertNotNull(read);
        assertEquals(LargeFileRules.TheirFileKind.VIDEO, read.kind);
        assertEquals(1920, read.width);
        assertEquals(1080, read.height);
        assertEquals(3_723_000L, read.durationMs);
        assertArrayEquals(poster, read.poster);
    }

    @Test
    public void a_sender_writes_what_the_cap_lets()
    {
        final JsonArray all = vectors.getAsJsonArray("beginTailWrite");
        assertTrue(all.size() >= 5);
        for (final JsonElement element : all)
        {
            final JsonObject one = element.getAsJsonObject();
            final byte[] tail = BeginTail.write(kindOf(one.get("kind").getAsString()), one.get("width").getAsInt(),
                                                one.get("height").getAsInt(), one.get("durationMs").getAsLong(),
                                                new byte[one.get("posterLength").getAsInt()]);
            if (one.get("expectLength").isJsonNull())
            {
                assertNull(one.toString(), tail);
            }
            else
            {
                assertEquals(one.toString(), one.get("expectLength").getAsInt(), tail.length);
            }
        }
    }

    @Test
    public void a_poster_is_checked_before_any_decoder()
    {
        final JsonArray all = vectors.getAsJsonArray("posterChecks");
        assertTrue(all.size() >= 4);
        for (final JsonElement element : all)
        {
            final JsonObject one = element.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final byte[] data = hex(one.get("hex"));
            final List<String> markers = new ArrayList<>();
            for (final JsonElement marker : one.getAsJsonArray("expectMarkers"))
            {
                markers.add(marker.getAsString());
            }
            assertEquals(what, markers, KqPhoto.jpegMarkers(data));
            final JsonArray sides = one.getAsJsonArray("expectSides");
            assertArrayEquals(what, new int[]{sides.get(0).getAsInt(), sides.get(1).getAsInt()},
                              BeginTail.jpegSides(data));
            final boolean drawn = one.get("expectDrawn").getAsBoolean();
            assertEquals(what, drawn, BeginTail.posterDrawn(data));
            // What fails a check never reaches the decoder: nothing is drawn of it.
            assertEquals(what, drawn, BeginTailPictures.blurredPoster(data) != null);
        }
    }

    @Test
    public void a_receiver_ignores_a_tail_that_does_not_hold()
    {
        final JsonArray all = vectors.getAsJsonArray("beginTailRead");
        assertTrue(all.size() >= 22);
        for (final JsonElement element : all)
        {
            final JsonObject one = element.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final byte[] begin = hex(one.get("hex"));
            final BeginTail.Tail tail = BeginTail.of(begin, begin.length);
            if (one.get("expect").isJsonNull())
            {
                assertNull(what, tail);
                continue;
            }
            final JsonObject said = one.getAsJsonObject("expect");
            assertNotNull(what, tail);
            assertEquals(what, said.get("kind").getAsString(), tail.kind.name().toLowerCase(Locale.ROOT));
            assertEquals(what, said.get("width").getAsInt(), tail.width);
            assertEquals(what, said.get("height").getAsInt(), tail.height);
            assertEquals(what, said.get("durationMs").getAsLong(), tail.durationMs);
            if (said.get("posterHex").isJsonNull())
            {
                assertNull(what, tail.poster);
            }
            else
            {
                assertArrayEquals(what, hex(said.get("posterHex")), tail.poster);
            }
        }
    }

    @Test
    public void a_photo_of_ours_gives_its_shape_and_a_poster() throws Exception
    {
        final Bitmap photo = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(photo);
        canvas.drawColor(Color.rgb(46, 134, 171));
        final Paint ground = new Paint();
        ground.setColor(Color.rgb(70, 90, 80));
        canvas.drawRect(0, 600, 1200, 900, ground);
        final File file = folder.newFile("IMG_2041.jpg");
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        final GroupMessage g = new GroupMessage();
        g.file_name = "IMG_2041.jpg";
        g.filename_fullpath = file.getAbsolutePath();
        g.msg_id_hash = "aa".repeat(32);
        final byte[] begin = new byte[BeginTail.BEGIN_V1_LENGTH];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x01, 0x12}, 0, begin, 0, 8);
        final byte[] name = "IMG_2041.jpg".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, begin, 44, name.length);
        // The sender's BEGIN carries it, made once and kept for every BEGIN of the file after.
        final byte[] carried = NgcGroupFileTransfer.withTail(begin, g);
        assertTrue(carried.length > BeginTail.BEGIN_V1_LENGTH);
        assertArrayEquals(carried, NgcGroupFileTransfer.withTail(begin, g));
        final BeginTail.Tail tail = BeginTail.of(carried, carried.length);
        assertNotNull(tail);
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, tail.kind);
        assertEquals(1200, tail.width);
        assertEquals(900, tail.height);
        assertNotNull(tail.poster);
        assertTrue(tail.poster.length <= BeginTail.POSTER_MAX_BYTES);
        assertTrue(KqPhoto.jpegIsClean(tail.poster));
        final int[] sides = BeginTail.jpegSides(tail.poster);
        assertTrue(Arrays.toString(sides), sides[0] == 160 && sides[1] == 120);
        assertNotNull(BeginTailPictures.blurredPoster(tail.poster));
        // A file is not a picture: its BEGIN is as before.
        final GroupMessage pdf = new GroupMessage();
        pdf.file_name = "notes.pdf";
        pdf.filename_fullpath = file.getAbsolutePath();
        pdf.msg_id_hash = "bb".repeat(32);
        assertArrayEquals(begin, NgcGroupFileTransfer.withTail(begin, pdf));
    }

    @Test
    public void the_tails_are_kept_by_file_id_up_to_the_limit()
    {
        final BeginTail.Tail tail = new BeginTail.Tail(LargeFileRules.TheirFileKind.VIDEO, 0, 0, 5000, null);
        for (int n = 0; n <= BeginTail.KEPT; n++)
        {
            BeginTail.keep(String.format(Locale.ROOT, "%064x", n), tail);
        }
        assertNull(BeginTail.theirs(String.format(Locale.ROOT, "%064x", 0)));
        assertEquals(5000L, BeginTail.theirs(String.format(Locale.ROOT, "%064X", BeginTail.KEPT)).durationMs);
        BeginTail.keep("cc".repeat(32), null);
        assertNull(BeginTail.theirs("cc".repeat(32)));
    }

    @Test
    public void the_receiver_keeps_the_tail_of_a_begin_of_v1_and_the_box_draws_it() throws Exception
    {
        final String transfer = bare(body(read(JAVA + "NgcGroupFileTransfer.java"),
                                          "static void handleIncomingBegin("));
        assertInOrder(transfer, bare("if (v2 == null)"), bare("BeginTail.keep(msgIdHex, BeginTail.of(data,"),
                      bare("if (isReceiveAlreadyComplete(groupId, msgIdHex))"));
        final String offer = bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static byte[] beginPacketFor("));
        assertTrue(offer.contains(bare("return withTail(buildBeginPacket(msgId, g.file_name, fileSize, totalChunks, "
                                       + "LargeFileRules.createdOf(g.sent_timestamp)), g);")));
        final String entry = read(JAVA + "AirFileEntry.java");
        assertInOrder(bare(body(entry, "private static void showBefore(")),
                      bare("final BeginTail.Tail tail = toldTail(e);"),
                      bare("(tail != null && tail.poster != null && !(e.community && e.accept != null))"),
                      bare("posterOf(e.fileId, tail.poster)"), bare("preview.setBackground(new BitmapDrawable("),
                      bare("poster != null ? R.color.kq_fixed_white : e.fill.meta"));
        assertTrue(bare(entry).contains(bare("e.fileId = m.msg_id_hash;")));
        assertTrue(bare(entry).contains(bare("tail.width > 0) ? new int[]{tail.width, tail.height}")));
    }
}
