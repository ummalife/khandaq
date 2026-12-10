package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Decision X-8 (design/DESIGN.md, "Components") on the question of a message's deletion (Delete for everyone, Delete
 * for me, Cancel): both answers delete, which cannot be taken back, so both are in the danger colour, and the dialog
 * is shown the way of every dialog of the design (AirUi.showDialog): Cancel in normal case and the second ink, the
 * focus starting on it. Before, Cancel stood in capitals in the accent and the answers in ink.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class DeleteQuestionInDangerTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void words_in_danger_are_whole_in_the_danger_colour_of_the_palette()
    {
        // The tokens' colours as the app's resources (Air's light side), as the other tests of the palette read them.
        final Context app = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final CharSequence words = AirUi.inDanger(app, "Delete for me");
        assertEquals("Delete for me", words.toString());
        assertTrue(words instanceof Spanned);
        final Spanned spanned = (Spanned) words;
        final ForegroundColorSpan[] spans = spanned.getSpans(0, words.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        assertEquals(0, spanned.getSpanStart(spans[0]));
        assertEquals(words.length(), spanned.getSpanEnd(spans[0]));
        assertEquals(AirUi.color(app, R.color.kq_danger), spans[0].getForegroundColor());
        assertEquals(BubbleTokens.color("kq_danger", false), spans[0].getForegroundColor());
    }

    @Test
    public void the_question_of_a_deletion_has_its_answers_in_danger_and_is_shown_as_destructive()
    {
        final String scope = bare(body(read(JAVA + "ToolbarActionMode.java"), "private void showDeleteScopeFor1on1("));
        assertTrue(scope.contains("newCharSequence[]{"
                                  + "AirUi.inDanger(context,context.getString(R.string.delete_for_everyone)),"
                                  + "AirUi.inDanger(context,context.getString(R.string.delete_for_me))};"));
        assertTrue(scope.contains(".setOnCancelListener(d->cancelled.run()).create();"
                                  + "AirUi.showDialog(context,scope,true);"));
        assertFalse("shown past the design's way", scope.contains(".show();"));
    }

    @Test
    public void the_trays_cancel_takes_the_same_words_in_danger()
    {
        final String tray = bare(body(read(JAVA + "AirChatPanel.java"), "private void showTrayActions("));
        assertTrue(tray.contains("labels.add(AirUi.inDanger(activity,activity.getString(R.string.air_tray_cancel)));"));
        assertFalse(tray.contains("newForegroundColorSpan("));
    }
}
