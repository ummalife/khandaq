package com.zoffcc.applications.trifa;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * KHANDAQ (task 26): the OpenGL ES of the circle recorder (docs/VIDEO-MESSAGES.md section 2): one EGL context that can
 * draw into a video encoder's input surface (EGL_RECORDABLE_ANDROID), an external texture the camera (or a decoder, for
 * a re-encode, or a test's made-up source) fills through a SurfaceTexture, and one program that draws that texture
 * into the current surface through a texture matrix (CircleGeometry). Every call on the one thread that made it.
 */
final class CircleGl
{
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    private static final String VERTEX = "uniform mat4 uTex;\n"
                                         + "attribute vec4 aPosition;\n"
                                         + "attribute vec4 aCoord;\n"
                                         + "varying vec2 vCoord;\n"
                                         + "void main() {\n"
                                         + "  gl_Position = aPosition;\n"
                                         + "  vCoord = (uTex * aCoord).xy;\n"
                                         + "}\n";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
                                           + "precision mediump float;\n"
                                           + "varying vec2 vCoord;\n"
                                           + "uniform samplerExternalOES sTexture;\n"
                                           + "void main() {\n"
                                           + "  gl_FragColor = texture2D(sTexture, vCoord);\n"
                                           + "}\n";
    /** The whole viewport as two triangles, and the texture's corners. */
    private static final float[] QUAD = {-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f};
    private static final float[] COORDS = {0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f};

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLConfig config;
    private EGLSurface idle = EGL14.EGL_NO_SURFACE;
    private int program;
    private int positionAt;
    private int coordAt;
    private int texAt;
    private final FloatBuffer quad = floats(QUAD);
    private final FloatBuffer coords = floats(COORDS);

    /** Makes the display, the context and the program, current on a 1 by 1 surface of its own. */
    void init()
    {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY)
        {
            throw new IllegalStateException("no EGL display");
        }
        final int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1))
        {
            throw new IllegalStateException("EGL not initialized");
        }
        final int[] attributes = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                                  EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                                  EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
        final EGLConfig[] configs = new EGLConfig[1];
        final int[] found = new int[1];
        if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, found, 0) || found[0] < 1)
        {
            throw new IllegalStateException("no recordable EGL config");
        }
        config = configs[0];
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                                         new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (context == EGL14.EGL_NO_CONTEXT)
        {
            throw new IllegalStateException("no EGL context");
        }
        idle = EGL14.eglCreatePbufferSurface(display, config,
                                             new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        makeCurrent(idle);
        program = link(VERTEX, FRAGMENT);
        positionAt = GLES20.glGetAttribLocation(program, "aPosition");
        coordAt = GLES20.glGetAttribLocation(program, "aCoord");
        texAt = GLES20.glGetUniformLocation(program, "uTex");
    }

    /** A surface to draw into: an encoder's input Surface, or the SurfaceTexture of a view on screen. */
    EGLSurface windowSurface(final Object surface)
    {
        final EGLSurface made = EGL14.eglCreateWindowSurface(display, config, surface, new int[]{EGL14.EGL_NONE}, 0);
        if (made == EGL14.EGL_NO_SURFACE)
        {
            throw new IllegalStateException("no EGL window surface");
        }
        return made;
    }

    void makeCurrent(final EGLSurface surface)
    {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context))
        {
            throw new IllegalStateException("eglMakeCurrent failed");
        }
    }

    /** Back on its own surface, so that a window surface can go. */
    void makeIdle()
    {
        makeCurrent(idle);
    }

    boolean swap(final EGLSurface surface)
    {
        return EGL14.eglSwapBuffers(display, surface);
    }

    void presentationTime(final EGLSurface surface, final long nanos)
    {
        EGLExt.eglPresentationTimeANDROID(display, surface, nanos);
    }

    void releaseSurface(final EGLSurface surface)
    {
        if ((surface != null) && (surface != EGL14.EGL_NO_SURFACE))
        {
            EGL14.eglDestroySurface(display, surface);
        }
    }

    /** A new external texture, for a SurfaceTexture. */
    int externalTexture()
    {
        final int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[0]);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S,
                               GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T,
                               GLES20.GL_CLAMP_TO_EDGE);
        return names[0];
    }

    void deleteTexture(final int texture)
    {
        GLES20.glDeleteTextures(1, new int[]{texture}, 0);
    }

    /** Draws {@code texture} over the whole {@code width} by {@code height} of the current surface. */
    void draw(final int texture, final float[] texMatrix, final int width, final int height)
    {
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glUniformMatrix4fv(texAt, 1, false, texMatrix, 0);
        GLES20.glEnableVertexAttribArray(positionAt);
        GLES20.glVertexAttribPointer(positionAt, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glEnableVertexAttribArray(coordAt);
        GLES20.glVertexAttribPointer(coordAt, 2, GLES20.GL_FLOAT, false, 0, coords);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(positionAt);
        GLES20.glDisableVertexAttribArray(coordAt);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0);
    }

    void release()
    {
        if (display != EGL14.EGL_NO_DISPLAY)
        {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (program != 0)
            {
                GLES20.glDeleteProgram(program);
                program = 0;
            }
            releaseSurface(idle);
            if (context != EGL14.EGL_NO_CONTEXT)
            {
                EGL14.eglDestroyContext(display, context);
            }
            EGL14.eglReleaseThread();
            EGL14.eglTerminate(display);
        }
        display = EGL14.EGL_NO_DISPLAY;
        context = EGL14.EGL_NO_CONTEXT;
        idle = EGL14.EGL_NO_SURFACE;
    }

    private static int link(final String vertex, final String fragment)
    {
        final int v = shader(GLES20.GL_VERTEX_SHADER, vertex);
        final int f = shader(GLES20.GL_FRAGMENT_SHADER, fragment);
        final int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        final int[] linked = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, linked, 0);
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        if (linked[0] != GLES20.GL_TRUE)
        {
            GLES20.glDeleteProgram(p);
            throw new IllegalStateException("program not linked");
        }
        return p;
    }

    private static int shader(final int type, final String source)
    {
        final int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        final int[] compiled = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] != GLES20.GL_TRUE)
        {
            GLES20.glDeleteShader(s);
            throw new IllegalStateException("shader not compiled");
        }
        return s;
    }

    private static FloatBuffer floats(final float[] values)
    {
        final FloatBuffer b = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder())
                                        .asFloatBuffer();
        b.put(values).position(0);
        return b;
    }
}
