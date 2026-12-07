package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 26): the square of a circle cut from a camera's picture (docs/VIDEO-MESSAGES.md section 2): the centre
 * square of the picture as it stands upright, the turn applied to the pixels and never left in a flag, and never
 * mirrored. These are the texture matrices the GL renderer of the recorder (CircleGl) draws with, in plain Java so that
 * the JVM tests check them.
 *
 * <p>Coordinates are those of a texture after the SurfaceTexture's own transform: 0 to 1, the origin at the bottom
 * left of the buffer as it comes, y up. The camera says how far its buffer must turn clockwise to stand upright
 * (CameraX's rotation degrees); the square is cut from the picture after that turn.
 */
final class CircleGeometry
{
    private CircleGeometry()
    {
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
