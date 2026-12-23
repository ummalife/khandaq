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
 * KHANDAQ (29.11): the knob on a voice note's wave, as in WhatsApp, in both players (VoicePlayerView for ours,
 * vVoicePlayerView for theirs) and in the row's swipe to reply. The players cannot be built in a JVM test here (they
 * inflate the app's layout), so this reads their sources, as the other wiring tests do.
 */
public class VoiceKnobWiringTest
{
    private static final String PLAYERS = "src/main/java/me/jagar/chatvoiceplayerlibrary/";
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[][] BOTH = {{"VoicePlayerView.java", "path"}, {"vVoicePlayerView.java", "vaudiopath"}};

    @Test
    public void the_wave_of_both_players_is_moved_by_its_knob_not_by_the_old_listener()
    {
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            assertTrue(player[0], code.contains("seekbarV.setKnobListener(knobListener);"));
            // the old listener played the note on every release, a paused one too
            assertFalse(player[0], code.contains("seekbarV.setOnSeekBarChangeListener("));
            assertFalse(player[0], code.contains("seekbarV.updatePlayerPercent("));
            assertTrue(player[0], code.contains("seekbarV.showPlayback(pos, dur, playing, "
                                                + "com.zoffcc.applications.trifa.ChatVoicePlaybackManager.speed());"));
        }
    }

    @Test
    public void letting_go_of_the_knob_goes_on_from_there_playing_only_what_played()
    {
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            // KHANDAQ (owner, 30.11): the rule is MediaSeek.Scrub's, the same for audio files and video
            final String set = between(code, "public void onKnobSet(final int positionMs) {", "public void onKnobDropped()");
            final int taken = set.indexOf("final boolean resume = scrub.release(playsNow());");
            final int seek = set.indexOf("ChatVoicePlaybackManager.seekTo(" + player[1] + ", positionMs);");
            final int rule = set.indexOf("if (resume) {");
            final int play = set.indexOf("ChatVoicePlaybackManager.play(" + player[1] + ", IS_VFS);");
            assertTrue(player[0], (taken >= 0) && (taken < seek) && (seek < rule) && (rule < play));
            assertEquals(player[0], 1, count(set, "ChatVoicePlaybackManager.play("));
            assertTrue(player[0], code.contains("private final MediaSeek.Scrub scrub = new MediaSeek.Scrub();"));

            final String grabbed = between(code, "public void onKnobGrabbed() {", "public void onKnobMoved(");
            assertTrue(player[0], grabbed.contains("scrub.take(playsNow());"));
            final String dropped = between(code, "public void onKnobDropped() {", "renderFromManager();");
            assertTrue(player[0], dropped.contains("scrub.drop();"));
        }
    }

    @Test
    public void the_time_follows_the_finger_and_the_ticks_keep_off_it_meanwhile()
    {
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            final String moved = between(code, "public void onKnobMoved(final int positionMs) {", "public void onKnobSet(");
            assertTrue(player[0], moved.contains("txtProcess.setText(MediaSeek.time(positionMs));"));
            final String ui = between(code, "private void applyPlaybackUi(", "private void applySpeedUi(");
            assertTrue(player[0], ui.contains("if (!seekbarV.isKnobHeld()) {"));
            assertEquals(player[0], 1, count(ui, "txtProcess.setText("));
            // a note that plays runs on to its end; the reset shows at rest only, and Play starts there (MediaSeek)
            assertTrue(player[0], ui.contains("final int pos = (!playing && MediaSeek.atEnd(rawPos, dur)) ? 0 : rawPos;"));
        }
    }

    @Test
    public void the_time_played_is_where_the_knob_stands_and_a_seek_brings_the_next_tick()
    {
        // inbox #82: the time goes neither back and forth nor to the player's old place, as the knob does not
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            final String ui = between(code, "private void applyPlaybackUi(", "private void applySpeedUi(");
            final int show = ui.indexOf("seekbarV.showPlayback(pos, dur, playing, ");
            final int shown = ui.indexOf("shownPos = seekbarV.shownPlaybackMs();");
            assertTrue(player[0], (show >= 0) && (show < shown));
            assertTrue(player[0], ui.contains("txtProcess.setText(playing && shownPos > 0 ? "
                                              + "MediaSeek.time(shownPos) : MediaSeek.length(dur));"));
        }
        // and the ticks go on after a seek of a note that plays, the first as soon as the player is there (task 49:
        // every player of a note is wired in one place, the one made again for the earpiece too)
        final String manager = flat(TRIFA + "ChatVoicePlaybackManager.java");
        final String sought = between(manager, "target.setOnSeekCompleteListener(", "private static void setSource(");
        assertTrue(sought.contains("if ((player == mp) && isPlaying()) { startTicker(); }"));
        assertTrue(sought.contains("notifyTickOnUi();"));
    }

    @Test
    public void a_length_not_known_yet_reads_dashes_and_not_another_notes()
    {
        // KHANDAQ (owner, 30.11): the label said "0:00" (a new bar's maximum is 100) or the length of the note a reused
        // row showed before; the time is MediaSeek's, the one for every player
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            final String tick = between(code, "public void onVoicePlaybackTick(", "OnClickListener speedClickListener");
            assertTrue(player[0], tick.contains("final int dur = Math.max(0, knownDurationMs);"));
            assertFalse(player[0], code.contains("seekBar.getMax()"));
            assertFalse(player[0], code.contains("convertSecondsToHMmSs"));
        }
    }

    @Test
    public void the_plain_bar_leaves_a_paused_note_paused_as_the_knob_does()
    {
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            final String start = between(code, "public void onStartTrackingTouch(SeekBar seekBar) {", "}");
            assertTrue(player[0], start.contains("scrub.take(playsNow());"));
            final String stop = between(code, "public void onStopTrackingTouch(SeekBar seekBar) {", "};");
            final int rule = stop.indexOf("if (!scrub.release(playsNow())) { return; }");
            final int play = stop.indexOf("ChatVoicePlaybackManager.play(" + player[1] + ", IS_VFS);");
            assertTrue(player[0], (rule >= 0) && (rule < play));
        }
    }

    @Test
    public void only_a_note_that_is_here_is_moved_in()
    {
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            final String render = between(code, "private void renderFromManager() {", "private void applyPlaybackUi(");
            assertTrue(player[0], render.contains("knownDurationMs = dur;"));
            final String ui = between(code, "private void applyPlaybackUi(", "private void applySpeedUi(");
            assertTrue(player[0], ui.contains("seekbarV.setSeekable(knownDurationMs > 0);"));
            // and the row shows the player only for a file that is complete (unchanged)
        }
        final String transfers = flat(TRIFA + "HelperFiletransfer.java");
        assertTrue(transfers.contains("if (!isMediaFileReadyForPlayback(path)) { player.setVisibility(View.GONE); return; }"));
    }

    @Test
    public void the_knob_keeps_the_rows_long_press_and_the_last_notes_drag_off()
    {
        for (final String[] player : BOTH)
        {
            final String code = flat(PLAYERS + player[0]);
            final String grabbed = between(code, "public void onKnobGrabbed() {", "public void onKnobMoved(");
            assertTrue(player[0], grabbed.contains("stopLongPress();"));
            final String stop = between(code, "private void stopLongPress() {", "OnClickListener imgPauseClickListener");
            assertTrue(player[0], stop.contains("android.view.MotionEvent.ACTION_CANCEL"));
            assertTrue(player[0], stop.contains("kqLongPressDetector.onTouchEvent(cancel);"));
            final String bind = between(code, "private void bindAudio(", "private void renderFromManager()");
            assertTrue(player[0], bind.contains("if (anotherNote) { seekbarV.dropKnob(); }"));
        }
    }

    @Test
    public void a_row_whose_knob_has_the_touch_does_not_swipe_to_reply()
    {
        final String swipe = flat(TRIFA + "ReplySwipeCallback.java");
        assertTrue(swipe.contains("if (rowHeld(viewHolder.itemView) || !sessions.allows(messageKeyOf(viewHolder))) { return 0; }"));
        // every touch lets go of a hold an earlier touch on its row left behind, before the knob takes it again
        final String watcher = between(swipe, "touchWatcher = new RecyclerView.SimpleOnItemTouchListener()", "public static void attach(");
        assertTrue(watcher.contains("sessions.touchDown(); releaseRow(view.findChildViewUnder(event.getX(), event.getY()));"));

        final String knob = flat(PLAYERS + "PlayerVisualizerSeekbar.java");
        final String touch = between(knob, "public boolean onTouchEvent(MotionEvent event) {", "public boolean performClick()");
        assertTrue(touch.contains("touch = TOUCH_KNOB; ReplySwipeCallback.holdRow(this, true);"));
        final String end = between(knob, "private void endTouch() {", "private void grow(");
        assertTrue(end.contains("ReplySwipeCallback.holdRow(this, false);"));
        // the hold mark is an id of its own
        assertTrue(read("src/main/res/values/ids.xml").contains("<item name=\"reply_swipe_row_held\" type=\"id\" />"));
    }

    @Test
    public void a_grab_ticks_once_and_keeps_the_list_from_scrolling()
    {
        final String knob = flat(PLAYERS + "PlayerVisualizerSeekbar.java");
        final String grab = between(knob, "private void grabKnob(final float x) {", "private void moveKnob(");
        assertTrue(grab.contains("parent.requestDisallowInterceptTouchEvent(true);"));
        assertTrue(grab.contains("performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);"));
        assertEquals(1, count(knob, "performHapticFeedback("));
        assertEquals(1, count(knob, "requestDisallowInterceptTouchEvent("));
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
        try
        {
            File file = new File(name);
            if (!file.exists())
            {
                file = new File("app/" + name);
            }
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError(name, e);
        }
    }
}
