package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.List;

/** KHANDAQ (task 55): Settings > Calls > Camera quality. The tests come first; each method here refuses. */
final class CameraQuality
{
    static final int HD = 0;
    static final int FULL_HD = 0;
    static final int HD_KBPS = 0;
    static final int FULL_HD_KBPS = 0;

    private CameraQuality()
    {
    }

    static int choice(@Nullable final String stored)
    {
        throw new UnsupportedOperationException("task 55");
    }

    static int effective(final int choice, final boolean fullHdAvailable)
    {
        throw new UnsupportedOperationException("task 55");
    }

    static int[] previewSize(final int choice, @Nullable final List<int[]> supported)
    {
        throw new UnsupportedOperationException("task 55");
    }

    static boolean holdsFullHd(@Nullable final Iterable<int[]> sizes)
    {
        throw new UnsupportedOperationException("task 55");
    }

    static int ceilingKbps(final int choice, final boolean fullHdAvailable)
    {
        throw new UnsupportedOperationException("task 55");
    }

    static int[] videoBox(final int choice, final boolean fullHdAvailable)
    {
        throw new UnsupportedOperationException("task 55");
    }

    static boolean fullHdAvailable(@Nullable final Context context)
    {
        throw new UnsupportedOperationException("task 55");
    }
}
