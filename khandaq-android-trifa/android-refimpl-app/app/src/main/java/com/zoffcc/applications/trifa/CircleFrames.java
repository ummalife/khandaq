package com.zoffcc.applications.trifa;

import android.view.Choreographer;

/**
 * KHANDAQ (APP-10, 15.12.2026): a step once a frame of the screen, from the frame after {@link #start} until
 * {@link #stop}, at the rate the screen draws at (120 Hz on a screen of 120 Hz): the ring of a circle that plays with
 * sound (CirclePlayback) and of one that records (CircleRecorder), which timers of 100 and 50 ms stepped 10 and 20
 * times a second. On the main thread, from the Choreographer that draws the app's frames.
 */
final class CircleFrames implements Choreographer.FrameCallback
{
    private final Runnable step;
    private boolean running;

    CircleFrames(final Runnable step)
    {
        this.step = step;
    }

    /** Steps from the next frame on, once a frame, also when it runs already. */
    void start()
    {
        running = true;
        next();
    }

    /** No step after this one, also when a step stops it. */
    void stop()
    {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public void doFrame(final long frameTimeNanos)
    {
        if (!running)
        {
            return;
        }
        step.run();
        if (running)
        {
            next();
        }
    }

    /** The next frame, with one step waiting at most: a second start, or a step that starts it again, adds none. */
    private void next()
    {
        final Choreographer frames = Choreographer.getInstance();
        frames.removeFrameCallback(this);
        frames.postFrameCallback(this);
    }
}
