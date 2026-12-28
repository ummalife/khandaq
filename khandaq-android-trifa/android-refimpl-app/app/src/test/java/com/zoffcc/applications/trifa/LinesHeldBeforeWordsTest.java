package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import static com.zoffcc.applications.trifa.ReadAfterTask.QUIET_MS;
import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-13 a3a, docs/SPOKEN.md section 4): a line in sight that says words as it shows them, through
 * SpokenOnce, held from before its first change, so that one change of it goes out, its words, as a screen reader
 * reads it: the words under the field of the caption of the preview as a key typed or pasted brings them
 * (MediaSendPreviewActivity.showCaptionLimit), and the lines under and over Send of New contact
 * (AirNewContactActivity.showAndSay). After a quiet moment a change of a line in sight goes out at once from the line,
 * and a screen reader reads it a moment later, once the task is done, from the line as it is then: a live region
 * described as the words, which would be said twice. Before Android 13 a line given the same text again tells that
 * too. The two screens cannot be built in a JVM test here: their helpers run on lines as the screens make them, and
 * the screens' wiring to them is read from their sources (MediaCaptionErrorTest, SpokenWiringTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 32, 33, 34})
public class LinesHeldBeforeWordsTest
{
    private static final String TOO_LONG = "The caption is too long: shorten it";
    private static final String NOT_LEFT = "The request did not leave. Try again.";
    private static final String NOT_SENT = "The request was not sent";
    /** Past the end of words said: the line no live region and no description again. */
    private static final long WORDS_END_MS = SpokenOnce.SAYING_MS + 2 * QUIET_MS;

    @Rule
    public final Screens screens = new Screens();
    private Context context;
    private AccessibilityManager accessibility;
    private ReadAfterTask reads;

    @Before
    public void setUp() throws Exception
    {
        // A frame every 16 ms, as on a phone.
        BubbleRows.framesOnTheClock();
        final ActivityController<Activity> screen = screens.build(Activity.class).setup();
        context = screen.get();
        reads = new ReadAfterTask(context);
        screen.get().setContentView(reads.root);
        // The window takes its views in a frame of its own, and only then its focus.
        BubbleRows.frames(2);
        screen.windowFocusChanged(true);
        reads.idle(0L);
        accessibility = ShadowAccessibilityManager.getInstance(context);
        shadowOf(accessibility).setEnabled(true);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void the_words_under_the_caption_come_as_one_change_of_their_line_its_words()
    {
        final TextView error = line(View.GONE, TOO_LONG);
        final SpokenOnce spoken = new SpokenOnce(error);
        reads.idle(QUIET_MS);

        // A key typed or pasted makes the caption too long for an album.
        reads.mark();
        final int from = reads.size();
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, false);
        reads.done(from);
        reads.idle(QUIET_MS);

        assertEquals(reads.since().toString(), View.VISIBLE, error.getVisibility());
        assertEquals(reads.since().toString(), 1, reads.told(error, TOO_LONG));
        assertEquals(reads.since().toString(), 1, reads.changes(error));
        assertEquals(reads.since().toString(), 1, reads.readAsLive(error));
    }

    @Test
    public void at_a_key_while_the_words_stay_their_line_tells_nothing_nor_as_they_go()
    {
        final TextView error = line(View.GONE, TOO_LONG);
        final SpokenOnce spoken = new SpokenOnce(error);
        reads.idle(QUIET_MS);
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, false);
        reads.idle(WORDS_END_MS);

        // Another key, the caption still too long.
        reads.mark();
        int from = reads.size();
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, false);
        reads.done(from);
        reads.idle(QUIET_MS);
        assertEquals(reads.since().toString(), 0, reads.changes(error));

        // The caption fits: the words go, with nothing said.
        reads.mark();
        from = reads.size();
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, true);
        reads.done(from);
        reads.idle(QUIET_MS);
        assertEquals(View.GONE, error.getVisibility());
        assertEquals(reads.since().toString(), 0, reads.told(error, TOO_LONG));
        assertEquals(reads.since().toString(), 0, reads.readAsLive(error));
    }

    @Test
    public void the_words_under_the_caption_that_come_again_are_said_again_as_one_change()
    {
        final TextView error = line(View.GONE, TOO_LONG);
        final SpokenOnce spoken = new SpokenOnce(error);
        reads.idle(QUIET_MS);
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, false);
        reads.idle(WORDS_END_MS);
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, true);
        reads.idle(QUIET_MS);

        // Too long again.
        reads.mark();
        final int from = reads.size();
        MediaSendPreviewActivity.showCaptionLimit(error, spoken, false);
        reads.done(from);
        reads.idle(QUIET_MS);

        assertEquals(reads.since().toString(), 1, reads.told(error, TOO_LONG));
        assertEquals(reads.since().toString(), 1, reads.changes(error));
        assertEquals(reads.since().toString(), 1, reads.readAsLive(error));
    }

    @Test
    public void words_on_a_line_under_send_out_of_sight_come_as_one_change_of_it_their_words()
    {
        final TextView why = line(View.GONE, "");
        final SpokenOnce spoken = new SpokenOnce(why);
        reads.idle(QUIET_MS);

        // The offer to a member of a group did not go: the words under Send.
        reads.mark();
        final int from = reads.size();
        AirNewContactActivity.showAndSay(why, spoken, NOT_LEFT);
        reads.done(from);
        reads.idle(QUIET_MS);

        assertEquals(NOT_LEFT, String.valueOf(why.getText()));
        assertEquals(View.VISIBLE, why.getVisibility());
        assertEquals(reads.since().toString(), 1, reads.told(why, NOT_LEFT));
        assertEquals(reads.since().toString(), 1, reads.changes(why));
        assertEquals(reads.since().toString(), 1, reads.readAsLive(why));
    }

    @Test
    public void the_same_words_again_on_a_line_under_send_in_sight_come_as_one_change_of_it()
    {
        final TextView why = line(View.GONE, "");
        final SpokenOnce spoken = new SpokenOnce(why);
        reads.idle(QUIET_MS);
        AirNewContactActivity.showAndSay(why, spoken, NOT_LEFT);
        reads.idle(WORDS_END_MS);

        // The offer asked for again did not go either: the same words on the line in sight.
        reads.mark();
        final int from = reads.size();
        AirNewContactActivity.showAndSay(why, spoken, NOT_LEFT);
        reads.done(from);
        reads.idle(QUIET_MS);

        assertEquals(reads.since().toString(), 1, reads.told(why, NOT_LEFT));
        assertEquals(reads.since().toString(), 1, reads.changes(why));
        assertEquals(reads.since().toString(), 1, reads.readAsLive(why));
    }

    @Test
    public void other_words_on_a_line_over_send_in_sight_come_as_one_change_of_it()
    {
        final TextView sendError = line(View.GONE, "");
        final SpokenOnce spoken = new SpokenOnce(sendError);
        reads.idle(QUIET_MS);
        AirNewContactActivity.showAndSay(sendError, spoken, NOT_SENT);
        reads.idle(WORDS_END_MS);

        // Send again, and another error on the line in sight.
        reads.mark();
        final int from = reads.size();
        AirNewContactActivity.showAndSay(sendError, spoken, NOT_LEFT);
        reads.done(from);
        reads.idle(QUIET_MS);

        assertEquals(NOT_LEFT, String.valueOf(sendError.getText()));
        assertEquals(reads.since().toString(), 1, reads.told(sendError, NOT_LEFT));
        assertEquals(reads.since().toString(), 1, reads.changes(sendError));
        assertEquals(reads.since().toString(), 1, reads.readAsLive(sendError));
    }

    // ---- helpers ----

    /** A line of a screen in the column, with its text, in the window, as the screens make it. */
    private TextView line(final int visibility, final String text)
    {
        final TextView line = new TextView(context);
        line.setText(text);
        line.setVisibility(visibility);
        reads.column.addView(line);
        BubbleRows.frames(2);
        return line;
    }
}
