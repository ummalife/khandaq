package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 26): the square of a circle cut from a camera's picture (docs/VIDEO-MESSAGES.md section 2): the centre
 * square of the picture as it stands upright, the turn applied to the pixels and never left in a flag, and never
 * mirrored. These are the texture matrices the GL renderer of the recorder (CircleGl) draws with, in plain Java so that
 * the JVM tests check them.
 *
 * <p>Coordinates are those of the buffer as the sensor gives it: 0 to 1, the origin at its bottom left, y up. The camera
 * says how far that buffer must turn clockwise to stand upright (CameraX's rotation degrees); the square is cut from
 * the picture after that turn.
 *
 * <p>KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2 "Upright"): a SurfaceTexture the camera fills carries the
 * camera's own turn in its transform matrix, and for the front camera a mirror (the camera service's buffer transform
 * of every output, CameraUtils::getRotationTransform, mirror mode AUTO: what lets a SurfaceView show a preview upright
 * and mirrored by itself). That turn and mirror are taken out of the matrix ({@link #rawBuffer}) before the square is
 * cut, so CameraX's turn is applied once and the file is never mirrored. Until 13.12.2026 they stayed in, and a circle
 * of a phone's camera came out turned and, from the front camera, mirrored.
 *
 * <p>KHANDAQ (task 43, section 2 "Mirror video messages"): with that setting on, the front camera's file is mirrored
 * on purpose, as its live circle shows it: the upright square mirrored left to right after the turn
 * ({@link #fileSquare}).
 */
final class CircleGeometry
{
    /** Under this a matrix entry counts as nought: entries of a buffer transform are 0 or plus or minus a scale. */
    private static final float NOUGHT = 1e-6f;

    private CircleGeometry()
    {
    }

    /**
     * The matrix to draw with: a SurfaceTexture's {@code st} without the turn and the mirror of its buffer transform
     * ({@link #rawBuffer}), then {@code square} (a {@link #squareUpright} of the buffer), both column-major.
     */
    static float[] drawn(final float[] st, final float[] square)
    {
        return multiply(rawBuffer(st), square);
    }

    /**
     * A SurfaceTexture's transform matrix without the turn and the mirror of the buffer's transform: what is left maps
     * the buffer as it came (origin at its bottom left, y up) to where it is sampled, its crop kept.
     *
     * <p>GLConsumer::computeTransformMatrix makes {@code st = FlipV * Crop * T}: T the buffer's transform (FLIP_H, then
     * FLIP_V, then ROT_90 of its flags, each mapping the unit square onto itself), Crop a scale of nought to one and a
     * shift, and FlipV the fixed flip from GL's convention to the memory's. The 2 by 2 of {@code FlipV * st} is that of
     * {@code Crop * T}, and a scale above nought keeps the signs and the noughts of T's: T is read from them and
     * {@code st * T^-1 = FlipV * Crop} is given back. A buffer with no transform (a made-up source, a decoder) comes
     * back as it was.
     */
    static float[] rawBuffer(final float[] st)
    {
        // The rows of FlipV * st: x as it is, y negated.
        final float xu = st[0];
        final float xv = st[4];
        final float yu = -st[1];
        final float yv = -st[5];
        // T's 2 by 2: x' = a*u + b*v (+1 where it is negative), y' = c*u + d*v (+1 likewise).
        final int a;
        final int b;
        final int c;
        final int d;
        if (Math.abs(xu) + Math.abs(yv) >= Math.abs(xv) + Math.abs(yu))
        {
            a = sign(xu);
            b = 0;
            c = 0;
            d = sign(yv);
        }
        else
        {
            a = 0;
            b = sign(xv);
            c = sign(yu);
            d = 0;
        }
        if ((a == 1) && (d == 1))
        {
            return st.clone();
        }
        // T^-1 of a signed permutation: its transpose, and the shift that keeps the unit square on itself.
        final float tx = ((a < 0) || (b < 0)) ? 1f : 0f;
        final float ty = ((c < 0) || (d < 0)) ? 1f : 0f;
        // T^-1(p) = T'^t (p - t): x = a*(px - tx) + c*(py - ty), y = b*(px - tx) + d*(py - ty).
        final float[] inverse = new float[16];
        inverse[10] = 1f;
        inverse[15] = 1f;
        set(inverse, a, c, -(a * tx + c * ty), b, d, -(b * tx + d * ty));
        return multiply(st, inverse);
    }

    /** -1, 0 or 1. */
    private static int sign(final float value)
    {
        if (value > NOUGHT)
        {
            return 1;
        }
        return (value < -NOUGHT) ? -1 : 0;
    }

    /**
     * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2): the turn of the file: the turn for how the phone is held
     * ({@code held}, level with the horizon), or the screen's while nothing said how it is held (-1: a made-up source,
     * a phone that lay flat from the start).
     */
    static int fileTurn(final int screen, final int held)
    {
        return (held < 0) ? normalized(screen) : normalized(held);
    }

    /**
     * KHANDAQ (task 30): how the phone is held, as the target rotation of a picture level with the horizon
     * ({@code Surface.ROTATION_0} to {@code ROTATION_270}), from an OrientationEventListener's degrees (0 upright, 90
     * with its left side up, 180 upside down, 270 with its right side up), as CameraX's documentation maps them; -1
     * for {@code ORIENTATION_UNKNOWN} (lying flat), which keeps the turn it had.
     */
    static int heldRotation(final int degrees)
    {
        if (degrees < 0)
        {
            return -1;
        }
        final int d = degrees % 360;
        if ((d >= 45) && (d < 135))
        {
            return android.view.Surface.ROTATION_270;
        }
        if ((d >= 135) && (d < 225))
        {
            return android.view.Surface.ROTATION_180;
        }
        if ((d >= 225) && (d < 315))
        {
            return android.view.Surface.ROTATION_90;
        }
        return android.view.Surface.ROTATION_0;
    }

    /**
     * The 4x4 matrix (column-major, as GL takes it) that takes a point (u, v) of the square the circle is written in to
     * the point of the buffer it shows: the centre square of the upright picture of a {@code bufferWidth} by
     * {@code bufferHeight} buffer that turns {@code rotationDegrees} clockwise to stand upright.
     */
    static float[] squareUpright(final int bufferWidth, final int bufferHeight, final int rotationDegrees)
    {
        final int turn = normalized(rotationDegrees);
        final boolean sideways = (turn == 90) || (turn == 270);
        final float uprightWidth = sideways ? bufferHeight : bufferWidth;
        final float uprightHeight = sideways ? bufferWidth : bufferHeight;
        final float side = Math.min(uprightWidth, uprightHeight);
        // The upright point of (u, v): X = 0.5 + (u - 0.5) * sx, Y = 0.5 + (v - 0.5) * sy.
        final float sx = (uprightWidth > 0f) ? side / uprightWidth : 1f;
        final float sy = (uprightHeight > 0f) ? side / uprightHeight : 1f;
        // X = a*u + c, Y = d*v + f.
        final float a = sx;
        final float c = 0.5f - 0.5f * sx;
        final float d = sy;
        final float f = 0.5f - 0.5f * sy;
        // The buffer's point of an upright one (X, Y): the turn undone.
        //   0:   (X, Y)          90: (1 - Y, X)
        //   180: (1 - X, 1 - Y)  270: (Y, 1 - X)
        final float[] m = new float[16];
        m[10] = 1f;
        m[15] = 1f;
        switch (turn)
        {
            case 90:
                // x = 1 - (d*v + f), y = a*u + c
                set(m, 0f, -d, 1f - f, a, 0f, c);
                break;
            case 180:
                set(m, -a, 0f, 1f - c, 0f, -d, 1f - f);
                break;
            case 270:
                // x = d*v + f, y = 1 - (a*u + c)
                set(m, 0f, d, f, -a, 0f, 1f - c);
                break;
            default:
                set(m, a, 0f, c, 0f, d, f);
                break;
        }
        return m;
    }

    /**
     * KHANDAQ (task 43, docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): the square of the file, the
     * {@link #squareUpright} of its turn, mirrored left to right when {@code mirrored} (CircleMirror.fileMirrored: the
     * live circle mirrored and the setting on).
     */
    static float[] fileSquare(final int bufferWidth, final int bufferHeight, final int rotationDegrees,
                              final boolean mirrored)
    {
        final float[] upright = squareUpright(bufferWidth, bufferHeight, rotationDegrees);
        return mirrored ? mirroredSquare(upright) : upright;
    }

    /**
     * {@code square} mirrored left to right after it: the point (u, v) of the frame shows what (1 - u, v) showed, so the
     * picture is mirrored as it stands upright, whatever the turn before.
     */
    static float[] mirroredSquare(final float[] square)
    {
        final float[] flip = identity();
        set(flip, -1f, 0f, 1f, 0f, 1f, 0f);
        return multiply(square, flip);
    }

    /** The whole buffer as it is: the identity, for a picture already square and upright (a re-encode). */
    static float[] identity()
    {
        final float[] m = new float[16];
        m[0] = 1f;
        m[5] = 1f;
        m[10] = 1f;
        m[15] = 1f;
        return m;
    }

    /** {@code a} times {@code b}, both 4x4 column-major. */
    static float[] multiply(final float[] a, final float[] b)
    {
        final float[] out = new float[16];
        for (int col = 0; col < 4; col++)
        {
            for (int row = 0; row < 4; row++)
            {
                float sum = 0f;
                for (int k = 0; k < 4; k++)
                {
                    sum += a[k * 4 + row] * b[col * 4 + k];
                }
                out[col * 4 + row] = sum;
            }
        }
        return out;
    }

    /** The point (u, v) through {@code m}: {x, y}. */
    static float[] apply(final float[] m, final float u, final float v)
    {
        return new float[]{m[0] * u + m[4] * v + m[12], m[1] * u + m[5] * v + m[13]};
    }

    /** 0, 90, 180 or 270 for any multiple of 90; anything else counts as 0. */
    static int normalized(final int degrees)
    {
        final int turn = ((degrees % 360) + 360) % 360;
        return ((turn % 90) == 0) ? turn : 0;
    }

    /** x = xu*u + xv*v + x0, y = yu*u + yv*v + y0, into a column-major 4x4. */
    private static void set(final float[] m, final float xu, final float xv, final float x0, final float yu,
                            final float yv, final float y0)
    {
        m[0] = xu;
        m[1] = yu;
        m[4] = xv;
        m[5] = yv;
        m[12] = x0;
        m[13] = y0;
    }
}
