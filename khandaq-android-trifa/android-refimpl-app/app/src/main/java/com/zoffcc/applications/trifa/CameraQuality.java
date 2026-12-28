package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Log;
import android.util.Size;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Settings > Calls > Camera quality, HD (the default) or Full
 * HD, and what each means: the size the camera of a call opens at, the most a call's video climbs to, and the box a
 * video recorded here is fitted into (VideoShrink). Full HD where the camera of calls cannot give 1920 by 1080 is HD,
 * and Settings shows it unavailable.
 */
final class CameraQuality
{
    private static final String TAG = "trifa.CameraQuality";

    /** The kept values of video_cam_resolution: HD, the default, and Full HD ("2" before VI2 too). */
    static final int HD = 1;
    static final int FULL_HD = 2;
    /** The most a call's video climbs to, and the rate of a video recorded here, kbit/s. */
    static final int HD_KBPS = 2000;
    static final int FULL_HD_KBPS = 4000;

    private static final int[] FULL_HD_SIZE = {1920, 1080};
    private static final int[] HD_SIZE = {1280, 720};
    /** What Standard was: the size a camera that has neither of the two opens at. */
    private static final int[] SMALL_SIZE = {640, 480};

    /** Whether the camera of calls gives 1920 by 1080, once asked; null before. */
    private static volatile Boolean fullHd;

    private CameraQuality()
    {
    }

    /** The choice a kept value reads as: "2" Full HD, anything else HD (Standard, "0", went). */
    static int choice(@Nullable final String stored)
    {
        if (stored == null)
        {
            return HD;
        }
        try
        {
            return Integer.parseInt(stored.trim()) == FULL_HD ? FULL_HD : HD;
        }
        catch (NumberFormatException e)
        {
            return HD;
        }
    }

    /** The choice in force: Full HD only where the camera of calls gives it. */
    static int effective(final int choice, final boolean fullHdAvailable)
    {
        return (choice == FULL_HD) && fullHdAvailable ? FULL_HD : HD;
    }

    /**
     * The size the camera of a call opens at for {@code choice}: its own where the camera lists it, else the next size
     * below it that the camera lists (1280 by 720, then 640 by 480). A camera that lists none of them, or nothing, is
     * asked for the size chosen, as it was before.
     */
    static int[] previewSize(final int choice, @Nullable final List<int[]> supported)
    {
        final int[][] ladder = (choice == FULL_HD) ? new int[][]{FULL_HD_SIZE, HD_SIZE, SMALL_SIZE}
                                                   : new int[][]{HD_SIZE, SMALL_SIZE};
        if (supported != null)
        {
            for (final int[] wanted : ladder)
            {
                if (holds(supported, wanted))
                {
                    return wanted.clone();
                }
            }
        }
        return ladder[0].clone();
    }

    /** Whether {@code sizes} hold 1920 by 1080, wider than high. */
    static boolean holdsFullHd(@Nullable final Iterable<int[]> sizes)
    {
        return (sizes != null) && holds(sizes, FULL_HD_SIZE);
    }

    private static boolean holds(final Iterable<int[]> sizes, final int[] wanted)
    {
        for (final int[] size : sizes)
        {
            if ((size != null) && (size.length >= 2) && (size[0] == wanted[0]) && (size[1] == wanted[1]))
            {
                return true;
            }
        }
        return false;
    }

    /** The most a call's video climbs to, and the rate of a video recorded here: 4000 kbit/s for Full HD, else 2000. */
    static int ceilingKbps(final int choice, final boolean fullHdAvailable)
    {
        return effective(choice, fullHdAvailable) == FULL_HD ? FULL_HD_KBPS : HD_KBPS;
    }

    /** The ceiling of the choice in force on this phone (MainActivity reads it with the other settings). */
    static int ceilingKbps(@Nullable final Context context)
    {
        return ceilingKbps(MainActivity.PREF__video_cam_resolution, fullHdAvailable(context));
    }

    /** The box a video recorded here is fitted into, its long side and its short side: 1920 by 1080 or 1280 by 720. */
    static int[] videoBox(final int choice, final boolean fullHdAvailable)
    {
        return (effective(choice, fullHdAvailable) == FULL_HD ? FULL_HD_SIZE : HD_SIZE).clone();
    }

    /**
     * Whether the camera of calls, the front one or else the first at the back, gives 1920 by 1080. Asked through
     * camera2, which needs no permission and does not open the camera; kept once known. False with no phone to ask.
     */
    static boolean fullHdAvailable(@Nullable final Context context)
    {
        if (context == null)
        {
            return false;
        }
        final Boolean known = fullHd;
        if (known != null)
        {
            return known;
        }
        boolean found = false;
        try
        {
            final CameraManager cameras = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            final CameraCharacteristics camera = (cameras == null) ? null : cameraOfCalls(cameras);
            final StreamConfigurationMap map = (camera == null) ? null : camera.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            final Size[] sizes = (map == null) ? null : map.getOutputSizes(SurfaceTexture.class);
            if (sizes != null)
            {
                final List<int[]> all = new ArrayList<>(sizes.length);
                for (final Size size : sizes)
                {
                    all.add(new int[]{size.getWidth(), size.getHeight()});
                }
                found = holdsFullHd(all);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "fullHdAvailable: the cameras cannot be asked");
        }
        fullHd = found;
        return found;
    }

    /** The front camera, as a call opens it; else the first at the back (CameraWrapper.doOpenCamera_wrapper). */
    @Nullable
    private static CameraCharacteristics cameraOfCalls(final CameraManager cameras) throws Exception
    {
        CameraCharacteristics back = null;
        for (final String id : cameras.getCameraIdList())
        {
            final CameraCharacteristics camera = cameras.getCameraCharacteristics(id);
            final Integer facing = camera.get(CameraCharacteristics.LENS_FACING);
            if ((facing != null) && (facing == CameraCharacteristics.LENS_FACING_FRONT))
            {
                return camera;
            }
            if ((back == null) && (facing != null) && (facing == CameraCharacteristics.LENS_FACING_BACK))
            {
                back = camera;
            }
        }
        return back;
    }
}
