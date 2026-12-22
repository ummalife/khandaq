package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (task 43, SET-16; docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): Settings > Chats > Mirror video
 * messages, off by default. On, a circle of the front camera is written as its live circle shows it, mirrored; the back
 * camera's never is. A setting of this device, kept in the preferences of the space that is open, never in a backup.
 * A recording reads it once, as it starts (CircleRecorder).
 */
final class CircleMirror
{
    static final String PREF = "mirror_video_messages";

    private CircleMirror()
    {
    }

    static boolean isOn(final SharedPreferences prefs)
    {
        return (prefs != null) && prefs.getBoolean(PREF, false);
    }

    static void set(final SharedPreferences prefs, final boolean on)
    {
        prefs.edit().putBoolean(PREF, on).apply();
    }

    /**
     * The reference's {@code sent}: the file is mirrored when the live circle is (the front camera, as CameraX says,
     * TransformationInfo.isMirroring) and the setting is on; never otherwise.
     */
    static boolean fileMirrored(final boolean liveMirrored, final boolean on)
    {
        return liveMirrored && on;
    }
}
