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

    /** As before: the system never takes the screen in by itself. */
    static boolean autoEnter(final int sdk, final boolean systemCan, final int callState, final boolean explainingEnd,
                             final boolean finishing)
    {
        return false;
    }

    /** As before: the screen asks for picture in picture as the person leaves it, on every version of Android. */
    static boolean enterAsLeaving(final int sdk, final boolean systemCan, final int callState,
                                  final boolean explainingEnd, final boolean finishing)
    {
        return pictureInPicture(systemCan, callState, explainingEnd, finishing);
    }

    /** As before: Back does nothing on the call screen. */
    static boolean backMinimises(final boolean systemCan, final int callState, final boolean explainingEnd,
                                 final boolean finishing)
    {
        return false;
    }
}
