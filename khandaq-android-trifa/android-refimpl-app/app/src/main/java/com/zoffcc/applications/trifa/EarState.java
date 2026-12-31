package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): when a voice note, an audio file of a chat or a circle with sound
 * goes to the earpiece and back, with nothing of Android in it: EarPlayback gives it the sensor, the clock and the
 * phone and does what it asks; EarStateTest gives a clock and a phone of its own. Everything on the main thread.
 * <p>
 * Off: nothing is watched. Watching: a chat is on the screen and something plays with sound, and the proximity sensor
 * is listened to. At the ear: the sound goes on through the earpiece from where it was, and the screen is off.
 * <ul>
 * <li>A near within {@link #START_MS} of the start of watching was there before (a finger on the sensor, a sensor that
 * always says near): after it, only a far and then a near take the sound to the ear.</li>
 * <li>A near, with no output outside the phone (headphones, Bluetooth and the like) and no call: to the ear.</li>
 * <li>A far at the ear that lasts {@link #FAR_MS}: what plays pauses, as when another sound takes the audio focus, and
 * then the sound goes back to where it was; a private message never turns loud by itself. A shorter far is
 * nothing. A sensor that says the same far again and again (some report each reading, not only a change) says one
 * far: it lasts from the first.</li>
 * <li>An output outside the phone comes at the ear: the sound goes back, and so to it, without a pause.</li>
 * <li>Silence at the ear (the audio focus let go after its settle), or a recording that starts: the sound goes back at
 * once, and the screen stays off until the phone leaves the ear, as in a call.</li>
 * <li>The chat leaves the screen at the ear: what plays pauses, then the sound goes back.</li>
 * </ul>
 */
final class EarState
{
    /** A near this soon after watching starts was there before it. */
    static final long START_MS = 300L;
    /** A far at the ear counts once it has lasted this long, as the system's own screen waits for it. */
    static final long FAR_MS = 250L;

    /** What the state reads of the phone and asks of it. */
    interface Phone
    {
        long now();

        /** The proximity sensor, the earpiece and the lock that turns the screen off near the ear are there. */
        boolean capable();

        /** Headphones, Bluetooth, USB, a hearing aid or another output outside the phone is connected. */
        boolean outsideOutput();

        /** A call, ours or the phone's, or another app's call holds the audio. */
        boolean busy();

        /** The proximity sensor and the outputs are listened to, or no longer. */
        void listen(boolean on);

        /**
         * The sound to the earpiece, from where it is, and the screen off: false when it cannot be asked. KHANDAQ (task
         * 49): the audio answers later, and a no then comes as {@link #earRefused()}.
         */
        boolean toEar();

        /** The sound back to where it was; the screen stays off until the phone leaves the ear when asked to. */
        void fromEar(boolean screenWaitsForFar);

        /** What plays pauses and the chain ends, as a loss of the audio focus does. */
        void pauseAll();

        void later(Runnable task, long delayMs);

        void cancel(Runnable task);
    }

    enum Mode
    {
        OFF, WATCHING, EAR
    }

    private final Phone phone;
    private final Runnable away = this::away;
    private Mode mode = Mode.OFF;
    private boolean chatShown;
    private boolean sound;
    private long watchingSince;
    /** A near came at the start of watching, or the ear was given back near: a far comes before a near counts. */
    private boolean farNeeded;
    /** The last reading said near. */
    private boolean near;

    EarState(final Phone phone)
    {
        this.phone = phone;
    }

    Mode mode()
    {
        return mode;
    }

    boolean atTheEar()
    {
        return mode == Mode.EAR;
    }

    /** A chat came on the screen, or left it. */
    void chatShown(final boolean shown)
    {
        chatShown = shown;
        if (!shown && mode == Mode.EAR)
        {
            leave(true, near);
            return;
        }
        update();
    }

    /** Something plays with sound now (PlaybackFocus took the focus), or nothing does any more (it let it go). */
    void sound(final boolean on)
    {
        sound = on;
        if (!on && mode == Mode.EAR)
        {
            leave(false, near);
            return;
        }
        update();
    }

    /**
     * A voice note or a circle starts recording: it paused what played, and the ear goes at once, not after the focus's
     * settle, so that what the recording sets up is not undone by it.
     */
    void recordingStarts()
    {
        sound = false;
        if (mode == Mode.EAR)
        {
            leave(false, near);
            return;
        }
        update();
    }

    /** What the proximity sensor says. */
    void reading(final boolean isNear)
    {
        if (mode == Mode.OFF)
        {
            return;
        }
        final boolean wasNear = near;
        near = isNear;
        if (mode == Mode.EAR)
        {
            // Only a near ends a far; a far said again is the same far, or a sensor that repeats its reading more often
            // than FAR_MS would keep the sound at the ear for good after the phone left it.
            if (isNear)
            {
                phone.cancel(away);
            }
            else if (wasNear)
            {
                phone.later(away, FAR_MS);
            }
            return;
        }
        if (!isNear)
        {
            farNeeded = false;
            return;
        }
        if (phone.now() - watchingSince < START_MS)
        {
            farNeeded = true;
            return;
        }
        if (farNeeded || phone.outsideOutput() || phone.busy())
        {
            return;
        }
        mode = Mode.EAR;
        if (!phone.toEar())
        {
            mode = Mode.WATCHING;
            farNeeded = true;
        }
    }

    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the ear asked could not be had after all: the audio refused the
     * route, or a call of the app's own came while it was asked. Watching again, and as after a no at once, a far comes
     * before a near counts when the phone is still near.
     */
    void earRefused()
    {
        if (mode != Mode.EAR)
        {
            return;
        }
        phone.cancel(away);
        mode = Mode.WATCHING;
        farNeeded = near;
    }

    /** An output came or went. */
    void outputsChanged()
    {
        if (mode != Mode.EAR || !phone.outsideOutput())
        {
            return;
        }
        phone.cancel(away);
        mode = Mode.WATCHING;
        farNeeded = near;
        phone.fromEar(near);
    }

    private void away()
    {
        if (mode == Mode.EAR)
        {
            leave(true, false);
        }
    }

    /**
     * Off the ear and no longer watching: what plays pauses first when {@code pause} (else a moment of it would come
     * out loud), then the sound goes back.
     */
    private void leave(final boolean pause, final boolean screenWaitsForFar)
    {
        phone.cancel(away);
        mode = Mode.OFF;
        if (pause)
        {
            sound = false;
        }
        phone.listen(false);
        if (pause)
        {
            phone.pauseAll();
        }
        phone.fromEar(screenWaitsForFar);
    }

    private void update()
    {
        final boolean watch = chatShown && sound && phone.capable();
        if (watch && mode == Mode.OFF)
        {
            mode = Mode.WATCHING;
            watchingSince = phone.now();
            farNeeded = false;
            near = false;
            phone.listen(true);
        }
        else if (!watch && mode == Mode.WATCHING)
        {
            mode = Mode.OFF;
            phone.listen(false);
        }
    }
}
