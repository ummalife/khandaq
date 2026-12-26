package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 23, 06.12.2026): your own picture on a call, where it needs a running call and a camera. The owner's
 * iPhone showed its own picture on its side; on Android the frames we send went out turned by the display as well as
 * by the phone, so a display that turns with the phone (a tablet, a large screen, a window) sent us sideways; in
 * picture in picture they kept the turn of the moment it opened; a display turned half way round left the preview
 * upside down; and a drag the system took landed the box in the nearest corner, not the one it had. The rules
 * themselves are AirCallStage's (AirCallStageTest); here they are read where the call screen uses them.
 */
public class CallSelfViewWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String read(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + name)), StandardCharsets.UTF_8);
    }

    /** The source from the first occurrence of {@code from} to the first occurrence of {@code to} after it. */
    private static String between(final String source, final String from, final String to)
    {
        final int start = source.indexOf(from);
        assertTrue("missing: " + from, start >= 0);
        final int end = source.indexOf(to, start + from.length());
        assertTrue("missing after " + from + ": " + to, end > start);
        return source.substring(start, end);
    }

    @Test
    public void theFramesWeSendTurnByTheCameraAndThePhoneNeverByTheDisplay() throws IOException
    {
        final String rotation = between(read("CameraWrapper.java"), "static int getRotation()", "private void initCamera()");
        assertTrue(rotation.contains("AirCallStage.sendRotation("));
        assertFalse("the display's turn is counted again", rotation.contains("getDefaultDisplay"));
        assertFalse("the display's turn is counted again", rotation.contains("displayDegrees"));
    }

    @Test
    public void pictureInPictureKeepsFollowingHowThePhoneIsHeld() throws IOException
    {
        final String activity = read("CallingActivity.java");
        final String onPause = between(activity, "protected void onPause()", "\n    }\n");
        assertTrue("picture in picture lets the accelerometer go",
                   onPause.contains("isInPictureInPictureMode()") &&
                   onPause.contains("sensor_manager.unregisterListener(this, proximity_sensor);"));
        final String onStop = between(activity, "protected void onStop()", "\n    }\n");
        final int pip = onStop.indexOf("isInPictureInPictureMode()");
        final int gone = onStop.indexOf("screen_gone();");
        assertTrue("the screen gone, the accelerometer is kept", pip >= 0 && gone > pip);
        // CALL-04 (task 53): the screen goes out of sight in one place, from onStop and from the picture's close.
        assertTrue(between(activity, "private void screen_gone()", "\n    }\n")
                           .contains("sensor_manager.unregisterListener(this);"));
    }

    @Test
    public void aDisplayTurnedHalfWayRoundTurnsThePreview() throws IOException
    {
        final String activity = read("CallingActivity.java");
        final String listener = between(activity, "new DisplayManager.DisplayListener()", "\n    };\n");
        assertTrue(listener.contains("displayTurned();"));
        final String turned = between(activity, "private void displayTurned()", "\n    }\n");
        assertTrue(turned.contains("CameraWrapper.refreshDisplayOrientation();"));
        assertTrue(between(activity, "protected void onStart()", "\n    }\n").contains("registerDisplayListener(displayListener"));
        assertTrue(between(activity, "private void screen_gone()", "\n    }\n")
                           .contains("unregisterDisplayListener(displayListener)"));
    }

    @Test
    public void aDragTheSystemTakesGoesBackToItsCorner() throws IOException
    {
        final String gestures = read("AirCallStageController.java");
        final String cancel = between(gestures, "case MotionEvent.ACTION_CANCEL:", "return true;");
        assertTrue("a cancelled drag snaps to the nearest corner", cancel.contains("settle(v, 0f, 0f, true);"));
        final String up = between(gestures, "case MotionEvent.ACTION_UP:", "return true;");
        assertTrue(up.contains("settle(v, vx, vy, false);"));
        final String settle = between(gestures, "private void settle(", "\n        }\n");
        assertTrue(settle.contains("AirCallStage.releaseCorner(cancelled, tiles.corner()"));
    }
}
