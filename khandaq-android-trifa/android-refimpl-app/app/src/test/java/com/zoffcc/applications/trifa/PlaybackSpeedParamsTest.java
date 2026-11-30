package com.zoffcc.applications.trifa;

import android.app.Application;
import android.media.PlaybackParams;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11): every speed of voice notes and audio files keeps the voice's pitch (PlaybackParams with a
 * pitch of 1, set on the playing MediaPlayer), and the video viewer's own speed menu offers 1.25x as well.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PlaybackSpeedParamsTest
{
    @Test
    public void every_speed_keeps_the_pitch()
    {
        for (final float speed : VoicePlaybackSpeed.STEPS)
        {
            final PlaybackParams params = VoicePlaybackSpeed.params(speed);
            assertEquals(speed, params.getSpeed(), 0f);
            assertEquals(speed + "x", 1f, params.getPitch(), 0f);
        }
        assertEquals(1.25f, VoicePlaybackSpeed.params(1.25f).getSpeed(), 0f);
    }

    @Test
    public void the_video_viewers_speed_menu_has_one_and_a_quarter() throws ReflectiveOperationException
    {
        // Media3's controller (MediaViewerActivity's PlayerView) sets the speed with the pitch kept at 1 itself
        final Field field = androidx.media3.ui.PlayerControlView.class.getDeclaredField("PLAYBACK_SPEEDS");
        field.setAccessible(true);
        final float[] speeds = (float[]) field.get(null);
        boolean quarter = false;
        boolean normal = false;
        for (final float speed : speeds)
        {
            quarter |= (speed == 1.25f);
            normal |= (speed == 1f);
        }
        assertTrue(quarter);
        assertTrue(normal);
    }
}
