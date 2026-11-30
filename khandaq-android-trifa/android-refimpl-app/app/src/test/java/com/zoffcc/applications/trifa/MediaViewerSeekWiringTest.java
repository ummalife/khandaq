package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11): the video viewer's bar moves as a voice note's knob does (MediaSeek): TalkBack and the
 * arrow keys step 5 s, a paused video stays paused where the bar is let go, a video that ended under the finger plays
 * on from there, no "00:00" stands for a length not known yet, and a seek shows the wait on a paused video too. The
 * viewer cannot be built in a JVM test here (ExoPlayer, the app's layout), so this reads its sources, as the other
 * wiring tests do.
 */
public class MediaViewerSeekWiringTest
{
    private static final String VIEWER = "src/main/java/com/zoffcc/applications/trifa/MediaViewerActivity.java";
    private static final String LAYOUT = "src/main/res/layout/activity_media_viewer.xml";

    @Test
    public void the_bar_steps_five_seconds_and_hears_the_finger_once()
    {
        final String code = flat(VIEWER);
        final String create = between(code, "protected void onCreate(Bundle savedInstanceState) {", "if (ChatMediaHelper.MODE_VIDEO.equals(mode))");
        assertTrue(create.contains("bindTimeBar();"));
        final String bind = between(code, "private void bindTimeBar() {", "private boolean videoPlays()");
        // Media3's own bar, by its id: the viewer's swipe to close keeps off it
        assertTrue(bind.contains("final View bar = playerView.findViewById(R.id.exo_progress);"));
        assertTrue(bind.contains("((TimeBar) bar).setKeyTimeIncrement(MediaSeek.STEP_MS);"));
        assertTrue(bind.contains("((TimeBar) bar).addListener(scrubListener);"));
        // the bar outlives the player rebuilt on every start: its listener is added once
        assertEquals(1, count(code, "addListener(scrubListener)"));
        assertEquals(1, count(code, "bindTimeBar();"));
    }

    @Test
    public void a_paused_video_stays_paused_and_one_that_ended_under_the_finger_plays_on()
    {
        final String code = flat(VIEWER);
        assertTrue(code.contains("private final MediaSeek.Scrub scrub = new MediaSeek.Scrub();"));
        final String start = between(code, "public void onScrubStart(TimeBar timeBar, long position) {", "}");
        assertTrue(start.contains("scrub.take(videoPlays());"));
        final String stop = between(code, "public void onScrubStop(TimeBar timeBar, long position, boolean canceled) {", "};");
        assertTrue(stop.contains("if (canceled || (exoPlayer == null)) { scrub.drop(); return; }"));
        assertTrue(stop.contains("if (scrub.release(videoPlays())) { exoPlayer.play(); }"));
        assertFalse("the bar never pauses it", stop.contains("pause()"));
        // a seek or a wait for data is not a pause; the end is
        final String plays = between(code, "private boolean videoPlays() {", "}");
        assertTrue(plays.contains("exoPlayer.getPlayWhenReady()"));
        assertTrue(plays.contains("exoPlayer.getPlaybackState() != Player.STATE_ENDED"));
    }

    @Test
    public void no_bar_stands_before_the_length_is_known_and_the_wait_shows_on_a_paused_video()
    {
        final String code = flat(VIEWER);
        final String build = between(code, "private void startVideoPlayback(Uri playbackUri, String mimeType) {", "protected void onStart()");
        final int hidden = build.indexOf("playerView.setUseController(false);");
        final int attached = build.indexOf("playerView.setPlayer(exoPlayer);");
        assertTrue((hidden >= 0) && (hidden < attached));
        assertTrue(build.contains("if ((playbackState == Player.STATE_READY) && !playerView.getUseController()) "
                                  + "{ playerView.setUseController(true); playerView.showController(); }"));
        final String layout = read(LAYOUT);
        assertTrue(layout.contains("app:show_buffering=\"always\""));
        assertFalse(layout.contains("when_playing"));
        assertTrue(layout.contains("app:use_controller=\"true\""));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static String flat(final String name)
    {
        return AntispamOnRequestTest.code(read(name)).replaceAll("\\s+", " ");
    }

    private static String between(final String text, final String from, final String to)
    {
        final int start = text.indexOf(from);
        assertTrue("missing: " + from, start >= 0);
        final int end = text.indexOf(to, start + from.length());
        assertTrue("missing after " + from + ": " + to, end > start);
        return text.substring(start, end);
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File file = new File(root + name);
            if (file.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
