package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.khandaq.messenger.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #114): a search in a chat with a person or in a group that finds nothing says "Nothing found" over the
 * empty log, as the desktop ("The text could not be found.") and iOS say it; the log was empty and nothing was said.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchNothingFoundTest
{
    private static final String MAIN = "src/main/";

    @Test
    public void nothing_found_is_said_only_for_a_search_that_shows_no_message()
    {
        assertTrue(ChatSearchNothingFound.says(true, 0));
        assertFalse("a search that found messages", ChatSearchNothingFound.says(true, 3));
        assertFalse("no search: an empty conversation", ChatSearchNothingFound.says(false, 0));
        assertFalse(ChatSearchNothingFound.says(false, 3));
    }

    @Test
    public void the_words_come_and_go_with_the_rows_of_the_search()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final FrameLayout log = new FrameLayout(context);
        final TextView words = new TextView(context);
        words.setId(R.id.chat_search_nothing_found);
        words.setVisibility(View.GONE);
        log.addView(words);

        ChatSearchNothingFound.show(log, true, 0);
        assertEquals(View.VISIBLE, words.getVisibility());
        ChatSearchNothingFound.show(log, true, 1);
        assertEquals("a match came, and Nothing found stays", View.GONE, words.getVisibility());
        ChatSearchNothingFound.show(log, true, 0);
        ChatSearchNothingFound.show(log, false, 0);
        assertEquals("the search closed, and Nothing found stays", View.GONE, words.getVisibility());
        // A log not laid out yet, or one without the words: nothing to do.
        ChatSearchNothingFound.show(null, true, 0);
        ChatSearchNothingFound.show(new FrameLayout(context), true, 0);
    }

    @Test
    public void both_logs_have_the_words_hidden_and_read_out_when_they_come()
    {
        for (final String layout : new String[]{"message_list_layout.xml", "group_message_list_layout.xml"})
        {
            final String xml = read(MAIN + "res/layout/" + layout);
            final int at = xml.indexOf("android:id=\"@+id/chat_search_nothing_found\"");
            assertTrue(layout + " has no Nothing found", at >= 0);
            final String view = xml.substring(xml.lastIndexOf('<', at), xml.indexOf("/>", at));
            assertTrue(layout, view.startsWith("<TextView"));
            assertTrue(layout, view.contains("android:text=\"@string/global_search_no_results\""));
            assertTrue(layout, view.contains("android:visibility=\"gone\""));
            assertTrue(layout + ": TalkBack does not say it", view.contains("android:accessibilityLiveRegion=\"polite\""));
        }
    }

    @Test
    public void both_chats_answer_each_load_and_each_change_of_their_rows()
    {
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            final String code = AntispamOnRequestTest.code(read(MAIN + "java/com/zoffcc/applications/trifa/" + fragment));
            assertTrue(fragment + ": a query typed or a search closed is not answered",
                       body(code, "void on_log_loaded()").contains("refresh_nothing_found();"));
            assertTrue(fragment, body(code, "void refresh_nothing_found()").contains(
                    "ChatSearchNothingFound.show(getView(), search_filters_log(), (shown == null) ? 0 : shown.getItemCount());"));
            assertTrue(fragment + ": a message that comes under a search leaves Nothing found up",
                       code.contains("adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(nothing_found_refresh));"));
        }
    }

    @Test
    public void the_words_are_those_of_the_other_searches_in_every_language()
    {
        assertEquals("Nothing found", string("values"));
        assertEquals("Ничего не найдено", string("values-ru"));
        assertEquals("لا توجد نتائج", string("values-ar"));
        assertEquals("未找到相关内容", string("values-zh-rCN"));
    }

    private static String string(final String folder)
    {
        final String strings = read(MAIN + "res/" + folder + "/strings.xml");
        final String open = "<string name=\"global_search_no_results\">";
        final int start = strings.indexOf(open);
        assertTrue(folder + " has no global_search_no_results", start >= 0);
        return strings.substring(start + open.length(), strings.indexOf("</string>", start));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open, i + 1);
                }
            }
        }
        throw new AssertionError("no closing brace for " + head);
    }

    /** A file of the module; Gradle runs unit tests from the module directory, an IDE may use the project root. */
    private static String read(final String path)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File file = new File(root + path);
            if (file.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
