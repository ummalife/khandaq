package com.zoffcc.applications.trifa;

import android.view.Surface;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2 "Upright", vectors {@code uprights}): the picture of a circle from
 * a phone's camera stands upright and is never mirrored, whatever the sensor's mount, the camera and how the phone is
 * held.
 *
 * <p>The camera's SurfaceTexture is modelled as Android makes it: the camera service writes its buffer transform into
 * every output (CameraUtils::getRotationTransform, the mirror mode AUTO that CameraX 1.4 leaves: the sensor's turn, and
 * a mirror for the front camera), and GLConsumer::computeTransformMatrix turns that transform, the crop and the flip
 * from GL's convention to the memory's into the matrix {@code getTransformMatrix} gives. The sensor's buffer holds the
 * vector's four corners; CameraX's turn for the target rotation is CameraOrientationUtil.getRelativeImageRotation's.
 * The recorder's own step (CircleGeometry.drawn of squareUpright, what CircleEncoder draws with) is sampled at the
 * corners of the square, and the file must show the vector's corners.
 *
 * <p>KHANDAQ (task 43, section 2 "Mirror video messages", vectors {@code mirrored_file}): with that setting on, the
 * front camera's file is its live circle, through the same step (CircleGeometry.fileSquare).
 */
public class CircleUprightTest
{
    private static final String VECTORS = "../../../tools/video-messages/video_message_vectors.json";
    private static final int WIDTH = 640;
    private static final int HEIGHT = 480;
    /** NATIVE_WINDOW_TRANSFORM_* of system/window.h. */
    private static final int FLIP_H = 0x01;
    private static final int FLIP_V = 0x02;
    private static final int ROT_90 = 0x04;
    private static final int ROT_180 = FLIP_H | FLIP_V;
    private static final int ROT_270 = ROT_180 | ROT_90;
    private static final int[] TURNS = {0, 90, 180, 270};
    /** Where the corners of the square are read: inside it, away from the edges the filtering blends. */
    private static final float IN = 0.1f;

    private static JsonArray uprights;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        uprights = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                             .getAsJsonObject().getAsJsonArray("uprights");
        assertEquals("both cameras, every turn", 8, uprights.size());
    }

    // ---- Android, as the camera service and GLConsumer make the matrix ----

    /** CameraUtils::getRotationTransform with the mirror mode AUTO: the front camera is mirrored, flips before turns. */
    static int cameraTransform(final int sensorOrientation, final boolean front)
    {
        if (!front)
        {
            switch (sensorOrientation)
            {
                case 90:
                    return ROT_90;
                case 180:
                    return ROT_180;
                case 270:
                    return ROT_270;
                default:
                    return 0;
            }
        }
        switch (sensorOrientation)
        {
            case 90:
                return FLIP_H ^ ROT_270;
            case 180:
                return FLIP_H ^ ROT_180;
            case 270:
                return FLIP_H ^ ROT_90;
            default:
                return FLIP_H;
        }
    }

    /** android::mat4 of 16 values, column after column, as GLConsumer writes them. */
    private static float[] mat(final float... columns)
    {
        return columns.clone();
    }

    private static final float[] MTX_FLIP_H = mat(-1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 1, 0, 0, 1);
    private static final float[] MTX_FLIP_V = mat(1, 0, 0, 0, 0, -1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1);
    private static final float[] MTX_ROT_90 = mat(0, 1, 0, 0, -1, 0, 0, 0, 0, 0, 1, 0, 1, 0, 0, 1);

    /**
     * GLConsumer::computeTransformMatrix for a buffer of {@code width} by {@code height}, its crop rectangle (left, top,
     * right, bottom; null or the whole buffer for none) and its transform, with filtering of a YUV buffer.
     */
    static float[] surfaceMatrix(final int transform, final int width, final int height, final int[] crop)
    {
        float[] xform = CircleGeometry.identity();
        if ((transform & FLIP_H) != 0)
        {
            xform = CircleGeometry.multiply(xform, MTX_FLIP_H);
        }
        if ((transform & FLIP_V) != 0)
        {
            xform = CircleGeometry.multiply(xform, MTX_FLIP_V);
        }
        if ((transform & ROT_90) != 0)
        {
            xform = CircleGeometry.multiply(xform, MTX_ROT_90);
        }
        if (crop != null)
        {
            final float shrink = 1.0f;
            float tx = 0f;
            float ty = 0f;
            float sx = 1f;
            float sy = 1f;
            final int cropWidth = crop[2] - crop[0];
            final int cropHeight = crop[3] - crop[1];
            if (cropWidth < width)
            {
                tx = (crop[0] + shrink) / width;
                sx = (cropWidth - 2f * shrink) / width;
            }
            if (cropHeight < height)
            {
                ty = (height - crop[3] + shrink) / height;
                sy = (cropHeight - 2f * shrink) / height;
            }
            xform = CircleGeometry.multiply(mat(sx, 0, 0, 0, 0, sy, 0, 0, 0, 0, 1, 0, tx, ty, 0, 1), xform);
        }
        return CircleGeometry.multiply(MTX_FLIP_V, xform);
    }

    /** CameraOrientationUtil.getRelativeImageRotation: CameraX's turn of the sensor's buffer for a target rotation. */
    static int cameraXTurn(final int sensorOrientation, final boolean front, final int targetDegrees)
    {
        return front ? (sensorOrientation + targetDegrees) % 360 : (sensorOrientation - targetDegrees + 360) % 360;
    }

    // ---- the buffer and what is drawn of it ----

    private static JsonObject vector(final boolean front, final int turn)
    {
        for (final JsonElement e : uprights)
        {
            final JsonObject v = e.getAsJsonObject();
            if (v.get("camera").getAsString().equals(front ? "front" : "back") && (v.get("turn").getAsInt() == turn))
            {
                return v;
            }
        }
        throw new AssertionError("no vector of the " + (front ? "front" : "back") + " camera at " + turn);
    }

    /** The colour of a buffer whose corners are {@code corners}, at a point of memory (0, 0 its top left, y down). */
    private static String sample(final JsonObject corners, final float[] memory)
    {
        assertTrue("inside the buffer: " + memory[0] + ", " + memory[1],
                   memory[0] > 0f && memory[0] < 1f && memory[1] > 0f && memory[1] < 1f);
        final String row = (memory[1] < 0.5f) ? "top" : "bottom";
        final String column = (memory[0] < 0.5f) ? "left" : "right";
        return corners.get(row + "_" + column).getAsString();
    }

    /** The four corners of the 480 by 480 frame drawn with {@code m} from a buffer with {@code sensor}'s corners. */
    private static String[] drawnCorners(final float[] m, final JsonObject sensor)
    {
        // The frame's top is v = 1: GL's window rows start at its bottom.
        return new String[]{sample(sensor, CircleGeometry.apply(m, IN, 1f - IN)),
                            sample(sensor, CircleGeometry.apply(m, 1f - IN, 1f - IN)),
                            sample(sensor, CircleGeometry.apply(m, IN, IN)),
                            sample(sensor, CircleGeometry.apply(m, 1f - IN, IN))};
    }

    private static String[] corners(final JsonObject o)
    {
        return new String[]{o.get("top_left").getAsString(), o.get("top_right").getAsString(),
                            o.get("bottom_left").getAsString(), o.get("bottom_right").getAsString()};
    }

    private static String[] mirrored(final String[] c)
    {
        return new String[]{c[1], c[0], c[3], c[2]};
    }

    /** What the recorder draws: CircleEncoder's step, for the turn CameraX gives. */
    private static float[] recorder(final float[] st, final int turn)
    {
        return CircleGeometry.drawn(st, CircleGeometry.squareUpright(WIDTH, HEIGHT, turn));
    }

    // ---- the tests ----

    @Test
    public void the_model_of_the_surface_shows_a_preview_upright_and_the_front_camera_mirrored_as_a_surface_view_does()
    {
        // Held in its natural orientation, the camera's own transform alone stands the picture up on the screen, as
        // a SurfaceView shows it, and mirrors the front camera's: the model is the one the camera service designed.
        for (final int sensor : TURNS)
        {
            for (final boolean front : new boolean[]{false, true})
            {
                final JsonObject v = vector(front, cameraXTurn(sensor, front, 0));
                final float[] st = surfaceMatrix(cameraTransform(sensor, front), WIDTH, HEIGHT, null);
                final String[] file = corners(v.getAsJsonObject("file"));
                assertArrayEquals("sensor " + sensor + (front ? " front" : " back"), front ? mirrored(file) : file,
                                  drawnCorners(st, v.getAsJsonObject("sensor")));
            }
        }
    }

    @Test
    public void every_vector_through_the_recorder_for_every_mount_camera_and_hold_stands_upright_not_mirrored()
    {
        int checked = 0;
        for (final int sensor : TURNS)
        {
            for (final boolean front : new boolean[]{false, true})
            {
                for (final int held : TURNS)
                {
                    final int turn = cameraXTurn(sensor, front, held);
                    final JsonObject v = vector(front, turn);
                    final float[] st = surfaceMatrix(cameraTransform(sensor, front), WIDTH, HEIGHT, null);
                    final String what = v.get("case").getAsString() + ", sensor " + sensor + ", held " + held;
                    final String[] file = drawnCorners(recorder(st, turn), v.getAsJsonObject("sensor"));
                    assertArrayEquals(what + ": the file", corners(v.getAsJsonObject("file")), file);
                    // The live circle draws the same picture, and its view mirrors the front camera's (isMirroring).
                    assertArrayEquals(what + ": the live circle", corners(v.getAsJsonObject("live")),
                                      front ? mirrored(file) : file);
                    checked++;
                }
            }
        }
        assertEquals(32, checked);
    }

    @Test
    public void with_mirror_video_messages_on_the_front_cameras_file_is_its_live_circle_and_the_back_ones_as_ever()
    {
        int checked = 0;
        for (final int sensor : TURNS)
        {
            for (final boolean front : new boolean[]{false, true})
            {
                for (final int held : TURNS)
                {
                    final int turn = cameraXTurn(sensor, front, held);
                    final JsonObject v = vector(front, turn);
                    final float[] st = surfaceMatrix(cameraTransform(sensor, front), WIDTH, HEIGHT, null);
                    final String what = v.get("case").getAsString() + ", sensor " + sensor + ", held " + held;
                    // CameraX mirrors the live circle of the front camera only (TransformationInfo.isMirroring), and
                    // the recorder takes that mirror for the file while the setting is on (CircleRecorder).
                    final boolean on = CircleMirror.fileMirrored(front, true);
                    assertEquals(what, front, on);
                    assertFalse(what + ": off, never", CircleMirror.fileMirrored(front, false));
                    final String[] file = drawnCorners(
                            CircleGeometry.drawn(st, CircleGeometry.fileSquare(WIDTH, HEIGHT, turn, on)),
                            v.getAsJsonObject("sensor"));
                    assertArrayEquals(what + ": the file", corners(v.getAsJsonObject("mirrored_file")), file);
                    assertArrayEquals(what + ": what the live circle showed", corners(v.getAsJsonObject("live")), file);
                    // Off, the same step writes the file of before.
                    assertArrayEquals(what + ": off", corners(v.getAsJsonObject("file")), drawnCorners(
                            CircleGeometry.drawn(st, CircleGeometry.fileSquare(WIDTH, HEIGHT, turn, false)),
                            v.getAsJsonObject("sensor")));
                    checked++;
                }
            }
        }
        assertEquals(32, checked);
    }

    @Test
    public void the_mirror_comes_after_the_turn_and_keeps_the_centre_square()
    {
        // A buffer mirrored before a sideways turn would come out upside down and not mirrored: the square is mirrored
        // as it stands, so its centre stays and only left and right change places.
        for (final int turn : TURNS)
        {
            final float[] upright = CircleGeometry.squareUpright(WIDTH, HEIGHT, turn);
            final float[] mirrored = CircleGeometry.fileSquare(WIDTH, HEIGHT, turn, true);
            for (final float[] at : new float[][]{{IN, IN}, {1f - IN, IN}, {IN, 1f - IN}, {0.5f, 0.5f}, {0.3f, 0.8f}})
            {
                assertArrayEquals("turn " + turn + " at " + at[0] + ", " + at[1],
                                  CircleGeometry.apply(upright, 1f - at[0], at[1]),
                                  CircleGeometry.apply(mirrored, at[0], at[1]), 1e-6f);
            }
        }
    }

    @Test
    public void a_made_up_source_whose_surface_has_no_transform_stands_upright_the_same()
    {
        // CircleTestSource draws into its surface with a canvas: no buffer transform, only GLConsumer's flip.
        for (final JsonElement e : uprights)
        {
            final JsonObject v = e.getAsJsonObject();
            final float[] st = surfaceMatrix(0, WIDTH, HEIGHT, null);
            assertArrayEquals(v.get("case").getAsString(), corners(v.getAsJsonObject("file")),
                              drawnCorners(recorder(st, v.get("turn").getAsInt()), v.getAsJsonObject("sensor")));
        }
    }

    @Test
    public void the_buffer_transform_is_taken_out_and_the_crop_kept()
    {
        final int[] crop = {0, 4, WIDTH, HEIGHT - 4};
        final int[] all = {0, ROT_90, ROT_180, ROT_270, FLIP_H, FLIP_V, FLIP_H | ROT_90, FLIP_V | ROT_90};
        for (final int[] c : new int[][]{null, crop})
        {
            final float[] plain = surfaceMatrix(0, WIDTH, HEIGHT, c);
            for (final int transform : all)
            {
                assertArrayEquals("transform " + transform + (c == null ? "" : " with a crop"), plain,
                                  CircleGeometry.rawBuffer(surfaceMatrix(transform, WIDTH, HEIGHT, c)), 1e-6f);
            }
        }
    }

    @Test
    public void the_file_turns_as_the_phone_is_held_and_as_the_screen_while_nothing_says_how()
    {
        assertEquals(90, CircleGeometry.fileTurn(90, -1));
        assertEquals(0, CircleGeometry.fileTurn(90, 0));
        assertEquals(180, CircleGeometry.fileTurn(270, 180));
        assertEquals(270, CircleGeometry.fileTurn(0, 270));
        // OrientationEventListener's degrees (0 upright, 90 its left side up, 180 upside down, 270 its right side up)
        // as CameraX's documentation maps them to a target rotation; lying flat keeps what it had.
        assertEquals(Surface.ROTATION_0, CircleGeometry.heldRotation(0));
        assertEquals(Surface.ROTATION_0, CircleGeometry.heldRotation(44));
        assertEquals(Surface.ROTATION_0, CircleGeometry.heldRotation(315));
        assertEquals(Surface.ROTATION_270, CircleGeometry.heldRotation(45));
        assertEquals(Surface.ROTATION_270, CircleGeometry.heldRotation(90));
        assertEquals(Surface.ROTATION_180, CircleGeometry.heldRotation(180));
        assertEquals(Surface.ROTATION_90, CircleGeometry.heldRotation(270));
        assertEquals(Surface.ROTATION_90, CircleGeometry.heldRotation(314));
        assertEquals(-1, CircleGeometry.heldRotation(-1));
    }

    @Test
    public void the_live_circle_follows_the_screen_and_the_file_how_the_phone_is_held()
    {
        // A back camera mounted at 90, the screen upright, the phone held on its side (its left side up): the file
        // takes CameraX's turn for that hold, the live circle the screen's, each from the same buffer.
        final int sensor = 90;
        final int heldDegrees = 270;
        final JsonObject held = vector(false, cameraXTurn(sensor, false, heldDegrees));
        final float[] st = surfaceMatrix(cameraTransform(sensor, false), WIDTH, HEIGHT, null);
        final int fileTurn = CircleGeometry.fileTurn(cameraXTurn(sensor, false, 0),
                                                     cameraXTurn(sensor, false, heldDegrees));
        assertArrayEquals(corners(held.getAsJsonObject("file")),
                          drawnCorners(recorder(st, fileTurn), held.getAsJsonObject("sensor")));
    }
}
