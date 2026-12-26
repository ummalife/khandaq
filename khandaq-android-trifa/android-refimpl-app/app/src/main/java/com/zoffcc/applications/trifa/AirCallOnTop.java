package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (CALL-04, task 53; docs/CALL-ON-TOP.md section 9): when the call screen goes into the system's picture in
 * picture on Android. A call that rings or is on goes into it on a device that has it, never a call that is over, a
 * screen that closes or a screen that says why a call could not go on. How it goes in differs by version: Android 12
 * and later take the screen in themselves as the person leaves it, Android 8 to 11 are asked as the person leaves
 * it; Back minimises it as the minimise does. The call screen passes its scene (CallingActivity).
 */
final class AirCallOnTop
{
    /** Android 12 (Build.VERSION_CODES.S), the first that takes the screen in by itself. */
    static final int AUTO_ENTER_SDK = 31;

    private AirCallOnTop()
    {
    }

    /**
     * The call screen may stand in picture in picture now: a call that rings or is on ({@code callState} not 0), on
     * a device that has picture in picture, the screen not closing and not saying why a call could not go on.
     */
    static boolean pictureInPicture(final boolean systemCan, final int callState, final boolean explainingEnd,
                                    final boolean finishing)
    {
        return systemCan && (callState != 0) && !explainingEnd && !finishing;
    }

    /**
     * Android 12 and later take the call screen into picture in picture by themselves as the person leaves it, while
     * it may stand there (PictureInPictureParams.Builder.setAutoEnterEnabled).
     */
    static boolean autoEnter(final int sdk, final boolean systemCan, final int callState, final boolean explainingEnd,
                             final boolean finishing)
    {
        return (sdk >= AUTO_ENTER_SDK) && pictureInPicture(systemCan, callState, explainingEnd, finishing);
    }

    /**
     * Android 8 to 11 are asked as the person leaves the screen (Activity.onUserLeaveHint); Android 12 and later take
     * it in themselves (autoEnter), so the screen does not ask them again.
     */
    static boolean enterAsLeaving(final int sdk, final boolean systemCan, final int callState,
                                  final boolean explainingEnd, final boolean finishing)
    {
        return (sdk < AUTO_ENTER_SDK) && pictureInPicture(systemCan, callState, explainingEnd, finishing);
    }

    /** Back minimises a call that picture in picture can take, as the minimise does, and does nothing otherwise. */
    static boolean backMinimises(final boolean systemCan, final int callState, final boolean explainingEnd,
                                 final boolean finishing)
    {
        return pictureInPicture(systemCan, callState, explainingEnd, finishing);
    }

    /**
     * The picture in picture was closed with its close: the screen is out of it and not started. The system stops the
     * screen while it is still in the picture (onStop keeps our camera then) and takes it out of the picture after;
     * a tap on the picture takes it out with the screen started, back in sight.
     */
    static boolean pictureClosed(final boolean inPicture, final boolean started)
    {
        return !inPicture && !started;
    }

    /**
     * Our video pauses as our camera stops with the screen out of sight: in a call that is answered, a camera of ours
     * that is on (our side does not go with sound alone), once. One rate of 0 takes toxav's video capability off, so
     * the other side shows our tile, not our last picture; a second could turn it on again (an XOR, as
     * AirCallStage.givesVideoRate says).
     */
    static boolean pausesOurVideo(final boolean answered, final boolean ourCameraOn, final boolean paused)
    {
        return answered && ourCameraOn && !paused;
    }

    /** Our video goes on as our camera opens again: where the screen paused it, our camera still on. */
    static boolean resumesOurVideo(final boolean paused, final boolean ourCameraOn)
    {
        return paused && ourCameraOn;
    }
}
