package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicYuvToRGB;
import android.renderscript.Type;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (group video frames, 17.12.2026): a picture of a group's live video (the sender's, or your own camera's)
 * drawn from its I420 frame (NgcVideoFrames) the way a call's video is drawn (MainActivity.allocate_video_buffer_1:
 * RenderScript's YUV to RGB, the frame typed YV12), on the group video's own thread, never on the main one.
 * <p>
 * Why: the group's pictures were drawn on the main thread by a converter that was switched off. Upstream TRIfA
 * switched it off for debugging ("DEBUG: disable RenderScript usage in GroupMessageListActivity", 2025-04-12, while
 * the support library's RenderScript failed), then moved the app to android.renderscript ("try to fix
 * renderscript", 2025-06-13), which the calls draw with since, but left the group's switched off; Khandaq took the
 * source so. Every frame then failed on a null converter: no picture of the sender, no picture of your camera, and
 * your camera's frames never reached the encoder, so the others saw nothing either.
 * <p>
 * The converter comes with the first frame after the video starts and goes as it stops (release). Each drawer has
 * two pictures and fills them in turn, so the one on the screen is not written while it is drawn.
 */
final class NgcVideoDrawer
{
    private static final String TAG = "trifa.NgcVideoDrawer";

    private static HandlerThread thread = null;
    private static Handler handler = null;

    private final Context context;
    private final int width;
    private final int height;
    @Nullable
    private RenderScript renderScript = null;
    @Nullable
    private ScriptIntrinsicYuvToRGB script = null;
    @Nullable
    private Allocation in = null;
    @Nullable
    private Allocation out = null;
    private final Bitmap[] pictures = new Bitmap[2];
    private int next = 0;

    /** A drawer of `width` x `height` pictures; nothing of RenderScript is made before the first frame. */
    NgcVideoDrawer(final Context context, final int width, final int height)
    {
        this.context = context.getApplicationContext();
        this.width = width;
        this.height = height;
    }

    /** The thread of the group's video: the camera's frames and the pictures; it starts with the first use. */
    static synchronized Handler handler()
    {
        if (handler == null)
        {
            thread = new HandlerThread("ngc-video");
            thread.start();
            handler = new Handler(thread.getLooper());
        }
        return handler;
    }

    /**
     * On the group video's thread: the I420 frame drawn into the next of the two pictures; that picture, or null
     * when the frame is short or the converter cannot be made here.
     */
    @Nullable
    synchronized Bitmap draw(final byte[] i420)
    {
        if ((i420 == null) || (i420.length < NgcVideoFrames.frameBytes(width, height)))
        {
            return null;
        }
        try
        {
            if (renderScript == null)
            {
                renderScript = RenderScript.create(context);
                script = ScriptIntrinsicYuvToRGB.create(renderScript, Element.U8_4(renderScript));
                final Type.Builder yuvType = new Type.Builder(renderScript, Element.U8(renderScript))
                        .setX(width).setY(height);
                yuvType.setYuvFormat(ImageFormat.YV12);
                in = Allocation.createTyped(renderScript, yuvType.create(), Allocation.USAGE_SCRIPT);
                final Type.Builder rgbaType = new Type.Builder(renderScript, Element.RGBA_8888(renderScript))
                        .setX(width).setY(height);
                out = Allocation.createTyped(renderScript, rgbaType.create(), Allocation.USAGE_SCRIPT);
            }
            Bitmap picture = pictures[next];
            if ((picture == null) || picture.isRecycled())
            {
                picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                pictures[next] = picture;
            }
            next = (next + 1) % pictures.length;
            in.copyFrom(i420);
            script.setInput(in);
            script.forEach(out);
            out.copyTo(picture);
            return picture;
        }
        catch (Throwable t)
        {
            HelperGeneric.logI(TAG, "draw:failed:" + t.getMessage());
            release();
            return null;
        }
    }

    /** The converter goes (the video stopped); the next frame makes it again. The pictures stay for the view. */
    synchronized void release()
    {
        try
        {
            if (in != null)
            {
                in.destroy();
            }
            if (out != null)
            {
                out.destroy();
            }
            if (script != null)
            {
                script.destroy();
            }
            if (renderScript != null)
            {
                renderScript.destroy();
            }
        }
        catch (Throwable ignored)
        {
        }
        in = null;
        out = null;
        script = null;
        renderScript = null;
    }

    /** The converter goes on the group video's thread, after any frame it draws now. */
    static void releaseLater(@Nullable final NgcVideoDrawer drawer)
    {
        if (drawer != null)
        {
            handler().post(drawer::release);
        }
    }
}
