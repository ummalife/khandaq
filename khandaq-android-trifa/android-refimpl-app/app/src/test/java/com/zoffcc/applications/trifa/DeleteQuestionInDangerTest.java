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
        // KHANDAQ (redesign v2, W2): the kit's question card (AirSheet), every answer a verb in danger, ours and theirs.
        final String scope = bare(body(read(JAVA + "ToolbarActionMode.java"), "private void showDeleteScopeFor1on1("));
        assertTrue(scope.contains("askDelete(chosen,newint[]{R.string.delete_for_everyone,R.string.delete_for_me},"));
        assertTrue(scope.contains("askDelete(chosen,newint[]{R.string.layout___delete},"));
        assertFalse("no delete without the question", scope.contains("if(!hasOwn){delete_selected_messages("));
        final String ask = bare(body(read(JAVA + "ToolbarActionMode.java"), "private void askDelete("));
        assertTrue(ask.contains("finalAirSheetsheet=AirSheet.create(context,question,null);"));
        assertTrue(ask.contains("sheet.verbThen(context.getString(verb),true,()->answer.accept(verb));"));
        assertTrue(ask.contains("context.getString(R.string.air_delete_message_question)"));
        assertTrue(ask.contains("R.plurals.air_delete_messages_question,chosen,chosen);"));
        assertFalse("shown past the design's way", ask.contains("AlertDialog"));
    }

    @Test
    public void the_question_has_its_words_for_one_and_for_several_in_the_languages_of_the_truth()
    {
        final String[][] words = {{"values", ">Delete this message?<", ">Delete %1$d messages?<"},
                                  {"values-ru", ">Удалить сообщение?<", ">Удалить %1$d сообщений?<"},
                                  {"values-ar", ">حذف هذه الرسالة؟<", ">حذف %1$d رسالتين؟<"},
                                  {"values-zh-rCN", ">删除这条消息？<", ">删除 %1$d 条消息？<"}};
        for (final String[] word : words)
        {
            final String strings = read("src/main/res/" + word[0] + "/strings.xml");
            assertTrue(word[0], strings.contains("<string name=\"air_delete_message_question\"" + word[1]));
            assertTrue(word[0], strings.contains("<plurals name=\"air_delete_messages_question\">"));
            assertTrue(word[0], strings.contains(word[2]));
        }
    }

    @Test
    public void the_trays_cancel_takes_the_same_words_in_danger()
    {
        final String tray = bare(body(read(JAVA + "AirChatPanel.java"), "private void showTrayActions("));
        assertTrue(tray.contains("labels.add(AirUi.inDanger(activity,activity.getString(R.string.air_tray_cancel)));"));
        assertFalse(tray.contains("newForegroundColorSpan("));
    }
}
