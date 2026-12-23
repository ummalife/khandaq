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
 * KHANDAQ (accessibility A-05 and A-15, WCAG 2.2.1): where what goes by itself takes its time from AirTimeout. The
 * words under a field and the send preview's words of a failed edit from AirComposerNotice.stayMs, with no timer for
 * a notice that stays; a band from AirTimeout.recommendedMs, as before; the video viewer's controls from
 * AirTimeout.controlsMs, as its player is built and as TalkBack is turned on or off. The screens cannot be built in a
 * JVM test here (the app's layouts, ExoPlayer), so this reads their sources, as the other wiring tests do.
 */
public class AirTimeoutWiringTest
{
    private static final String DIR = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_words_under_a_field_stay_their_time_and_a_notice_that_stays_has_no_timer()
    {
        final String code = flat(DIR + "AirComposerNotice.java");
        final String show = between(code, "void show(final CharSequence text, final boolean failed, "
                                          + "@Nullable final String code) {", "void end() {");
        assertTrue(show.contains("final long stay = stayMs(line.getContext(), details != null); "
                                 + "if (stay != AirTimeout.STAYS) { MAIN.postDelayed(timeout, stay); }"));
        assertEquals(1, count(code, "postDelayed(timeout"));
        assertTrue(code.contains("static long stayMs(final Context context, final boolean details) { return "
                                 + "AirTimeout.noticeMs(context, details ? 2 * SHOW_MS : SHOW_MS, details); }"));
    }

    @Test
    public void the_send_preview_says_a_failed_edit_as_long_as_the_words_under_a_field()
    {
        final String code = flat(DIR + "MediaSendPreviewActivity.java");
        final String say = between(code, "private void sayEditFailed() {", "private final Runnable restoreCounter");
        assertTrue(say.contains("counterView.postDelayed(restoreCounter, AirComposerNotice.stayMs(this, false));"));
        assertFalse(code.contains("AirComposerNotice.SHOW_MS"));
    }

    @Test
    public void a_band_stays_the_time_asked_for_acting_as_before()
    {
        final String code = flat(DIR + "AirBand.java");
        final String stay = between(code, "private static long recommendedStayMs(final Context context) {", "}");
        assertTrue(stay.contains("return AirTimeout.recommendedMs(context, AirBandRule.BAND_MS, true);"));
        assertTrue(code.contains("stayMs = AirBandRule.stayMs(recommendedStayMs(host));"));
        assertFalse(code.contains("getRecommendedTimeoutMillis"));
    }

    @Test
    public void the_videos_controls_take_their_time_as_its_player_is_built_and_as_talkback_turns()
    {
        final String code = flat(DIR + "MediaViewerActivity.java");
        final String time = between(code, "private void timeControls() {", "protected void onStart()");
        assertTrue(time.contains("playerView.setControllerShowTimeoutMs( "
                                 + "(int) AirTimeout.controlsMs(this, PlayerControlView.DEFAULT_SHOW_TIMEOUT_MS));"));
        assertEquals(1, count(code, "setControllerShowTimeoutMs("));
        final String build = between(code, "private void startVideoPlayback(Uri playbackUri, String mimeType) {",
                                     "private void timeControls()");
        assertTrue(build.contains("playerView.setPlayer(exoPlayer); timeControls();"));
        assertTrue(code.contains("private final AccessibilityManager.TouchExplorationStateChangeListener "
                                 + "readerSwitched = on -> timeControls();"));
        final String start = between(code, "protected void onStart() {", "protected void onStop()");
        assertTrue(start.contains("accessibility.addTouchExplorationStateChangeListener(readerSwitched);"));
        final String stop = between(code, "protected void onStop() {", "private void releasePlayer()");
        assertTrue(stop.contains("accessibility.removeTouchExplorationStateChangeListener(readerSwitched);"));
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
