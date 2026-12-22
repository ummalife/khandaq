package com.zoffcc.applications.trifa;

import android.app.Activity;

import androidx.media3.exoplayer.ExoPlayer;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 1): in the preview after Stop a tap on the circle pauses it where it
 * stands and the next plays it on; to the screen reader the circle is a button that says what it does, in the words a
 * circle's player has (Pause, Play). The overlay's drawings need the app's resources, which the unit tests lack, so its
 * wiring is read from its source, as CircleWiringTest reads it; the tap's work runs on the app's player.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CirclePreviewTapTest
{
    private static final String OVERLAY = "src/main/java/com/zoffcc/applications/trifa/CircleOverlay.java";

    @Test
    public void a_tap_pauses_the_circle_that_plays_and_the_next_plays_it_on()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        final ExoPlayer player = new ExoPlayer.Builder(screen.get()).build();
        try
        {
            player.play();
            assertTrue(player.getPlayWhenReady());
            CircleOverlay.toggle(player);
            assertFalse("a tap pauses it", player.getPlayWhenReady());
            CircleOverlay.toggle(player);
            assertTrue("the next plays it on", player.getPlayWhenReady());
        }
        finally
        {
            player.release();
            screen.pause().stop().destroy();
        }
    }

    @Test
    public void the_circle_says_what_a_tap_does_in_the_words_of_a_circles_player()
    {
        assertEquals(R.string.air_voice_pause, CircleOverlay.previewWords(true));
        assertEquals(R.string.circle_play, CircleOverlay.previewWords(false));
        // The words the conversation's circle offers the screen reader for the same work (CircleEntry.describe).
        final String entry = ChatPinsTest.bare(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/CircleEntry.java"));
        assertTrue(entry.contains("context.getString(R.string.circle_play)"));
        assertTrue(entry.contains("context.getString(R.string.air_voice_pause)"));
    }

    @Test
    public void only_the_circle_of_the_preview_takes_a_tap_and_it_is_a_button_that_says_what_it_does()
    {
        final String overlay = ChatPinsTest.bare(ChatPinsTest.read(OVERLAY));
        final String preview = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(OVERLAY),
                                                                   "void showPreview(final File file)"));
        ChatPinsTest.assertInOrder(preview, "made.play();", "player=made;",
                                   "round.setOnClickListener(v->togglePreview());",
                                   "round.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);",
                                   "info.setClassName(Button.class.getName());", "sayPreview();");
        // While it records a tap on the circle does nothing: the preview is the one place it is set.
        assertEquals(overlay.indexOf("round.setOnClickListener("), overlay.lastIndexOf("round.setOnClickListener("));
        final String toggle = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(OVERLAY), "void togglePreview()"));
        ChatPinsTest.assertInOrder(toggle, "if(player==null){return;}", "toggle(player);", "sayPreview();");
        assertTrue(overlay.contains(
                "round.setContentDescription(getContext().getString(previewWords(previewPlays())));"));
        // Send and Delete stay as they were: the tap changes nothing else.
        ChatPinsTest.assertInOrder(preview, "show(false,false,false,true);");
    }
}
