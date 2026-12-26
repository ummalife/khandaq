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
}
