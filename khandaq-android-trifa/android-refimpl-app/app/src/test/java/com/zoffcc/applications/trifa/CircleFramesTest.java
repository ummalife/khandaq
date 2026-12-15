package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-10, 15.12.2026): the rings of circles step once a frame of the screen (CircleFrames), here on frames of
 * 16 ms that come as the clock moves (BubbleRows.framesOnTheClock): a step a frame from the frame after its start, one
 * a frame however often it is started, none after its stop, also when its own step or another step of the same frame
 * stops it. A recording reads its time once a frame, which fills its ring (CircleOverlay.setElapsed), and no more once
 * it is dropped (the ring of a circle that plays: CirclePlaybackTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CircleFramesTest
{
    private ActivityController<Activity> screen;

    @Before
    public void framesOnTheClock()
    {
        BubbleRows.framesOnTheClock();
    }

    @After
    public void noTimeOfItsOwn()
    {
        CircleRecorder.elapsedForTests = null;
        if (screen != null)
        {
            screen.pause().stop().destroy();
        }
    }

    @Test
    public void it_steps_once_a_frame_from_the_frame_after_its_start_until_its_stop()
    {
        final int[] steps = {0};
        final CircleFrames frames = new CircleFrames(() -> steps[0]++);
        frames.start();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("nothing before the next frame", 0, steps[0]);
        BubbleRows.frames(1);
        assertEquals(1, steps[0]);
        frames.start();
        frames.start();
        BubbleRows.frames(5);
        assertEquals("started again, still once a frame", 6, steps[0]);
        frames.stop();
        BubbleRows.frames(5);
        assertEquals("none after its stop", 6, steps[0]);
    }

    @Test
    public void a_step_that_stops_it_is_its_last_and_one_that_starts_it_again_still_steps_once_a_frame()
    {
        final int[] steps = {0};
        final CircleFrames[] once = new CircleFrames[1];
        once[0] = new CircleFrames(() -> {
            if (++steps[0] == 3)
            {
                once[0].stop();
            }
        });
        once[0].start();
        BubbleRows.frames(8);
        assertEquals("the step that stopped it was its last", 3, steps[0]);

        final int[] again = {0};
        final CircleFrames[] restarted = new CircleFrames[1];
        restarted[0] = new CircleFrames(() -> {
            again[0]++;
            restarted[0].stop();
            restarted[0].start();
        });
        restarted[0].start();
        BubbleRows.frames(4);
        assertEquals("started again by its own step, still once a frame", 4, again[0]);
        restarted[0].stop();
    }

    @Test
    public void one_stopped_by_another_step_of_the_frame_it_waits_for_does_not_step_in_it()
    {
        final int[] steps = {0};
        final CircleFrames stopped = new CircleFrames(() -> steps[0]++);
        final CircleFrames stopper = new CircleFrames(stopped::stop);
        // The stopper waits first, so it steps first in the frame both wait for.
        stopper.start();
        stopped.start();
        BubbleRows.frames(3);
        stopper.stop();
        assertEquals(0, steps[0]);
    }

    /**
     * A circle that records reads its time once a frame, where a timer of 50 ms read it 20 times a second; dropped, it
     * reads it no more. The recorder is made as begin() makes it, without the camera and the codecs: an encoder never
     * started, and no overlay, whose drawings need the app's resources, which the unit tests lack.
     */
    @Test
    public void a_recording_reads_its_time_once_a_frame_and_no_more_once_dropped() throws Exception
    {
        screen = Robolectric.buildActivity(Activity.class).setup();
        final Activity activity = screen.get();
        final Constructor<CircleRecorder> make =
                CircleRecorder.class.getDeclaredConstructor(Activity.class, CircleRecorder.Host.class);
        make.setAccessible(true);
        final CircleRecorder recorder = make.newInstance(activity, new CircleRecorder.Host()
        {
            @Override
            public void send(final File file, final String name, final String tagHex)
            {
            }

            @Override
            public void say(final int text)
            {
            }
        });
        field("encoder").set(recorder, new CircleEncoder(new File(activity.getCacheDir(), "frames_test.mp4"),
                                                         VideoMessages.VIDEO_KBPS, null));
        final long from = SystemClock.uptimeMillis();
        final int[] reads = {0};
        CircleRecorder.elapsedForTests = () -> {
            reads[0]++;
            return SystemClock.uptimeMillis() - from;
        };
        ((CircleFrames) field("frames").get(recorder)).start();
        for (int i = 0; i < 12; i++)
        {
            final int read = reads[0];
            BubbleRows.frames(1);
            assertEquals("its time read once in frame " + i, read + 1, reads[0]);
        }
        recorder.cancel();
        final int atTheDrop = reads[0];
        BubbleRows.frames(6);
        assertEquals("nothing read once it was dropped", atTheDrop, reads[0]);
    }

    private static Field field(final String name) throws NoSuchFieldException
    {
        final Field f = CircleRecorder.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
