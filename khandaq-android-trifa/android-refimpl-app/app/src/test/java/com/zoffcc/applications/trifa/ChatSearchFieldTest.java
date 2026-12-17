package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03): the search of a conversation is the kit's field in its header (ChatSearchField over
 * AirQueryField) and does what SearchView did (MSG-13, docs/CHAT-SEARCH.md section 4): the words go to the search as
 * they change and on the search key; the X empties words there are; with none it closes the search through the close
 * listener; folding with words empties them first, as SearchView's X.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatSearchFieldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static final class Pill
    {
        final LinearLayout root;
        final EditText words;
        final ImageButton x;
        final ImageButton close;

        Pill(final Activity screen)
        {
            root = new LinearLayout(screen);
            words = new EditText(screen);
            words.setId(R.id.air_query_input);
            root.addView(words);
            x = new ImageButton(screen);
            x.setId(R.id.air_query_clear);
            root.addView(x);
            close = new ImageButton(screen);
            close.setId(R.id.air_query_action);
            close.setVisibility(View.GONE);
            root.addView(close);
            screen.setContentView(root);
        }
    }

    @Test
    public void the_words_go_to_the_search_and_the_xs_empty_them_then_close_it()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final Pill pill = new Pill(screen);
        // The unit tests have no app resources: the platform's glyph and word for the close.
        final ChatSearchField search = ChatSearchField.bind(pill.root, android.R.drawable.ic_menu_close_clear_cancel,
                                                            android.R.string.cancel);
        final List<String> heard = new ArrayList<>();
        search.setOnQueryTextListener(new ChatSearchField.QueryListener()
        {
            @Override
            public boolean onQueryTextSubmit(final String query)
            {
                heard.add("submit " + query);
                return false;
            }

            @Override
            public boolean onQueryTextChange(final String query)
            {
                heard.add("change " + query);
                return true;
            }
        });
        final int[] closed = {0};
        search.setOnCloseListener(() -> {
            closed[0]++;
            return false;
        });

        // No words: the close glyph stands, the X does not.
        assertEquals(View.VISIBLE, pill.close.getVisibility());
        assertEquals(View.GONE, pill.x.getVisibility());

        pill.words.setText("tent");
        assertEquals("change tent", heard.get(heard.size() - 1));
        assertEquals(View.VISIBLE, pill.x.getVisibility());
        assertEquals(View.GONE, pill.close.getVisibility());
        pill.words.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        assertEquals("submit tent", heard.get(heard.size() - 1));

        // Folding with words empties them first, as SearchView's X; the search stays open.
        search.setIconified(true);
        assertEquals("", pill.words.getText().toString());
        assertEquals("change ", heard.get(heard.size() - 1));
        assertEquals(0, closed[0]);

        // With no words the close glyph closes it.
        pill.close.performClick();
        assertEquals(1, closed[0]);

        // As the screens close it: the words emptied, then folded.
        search.setQuery("x", false);
        search.setQuery("", false);
        search.setIconified(true);
        assertEquals(2, closed[0]);
        // Unfolded, it takes the focus.
        search.setIconified(false);
        assertTrue(pill.words.hasFocus());
        search.setVisibility(View.GONE);
        assertEquals(View.GONE, search.getVisibility());
    }

    @Test
    public void both_conversations_search_in_the_kits_field()
    {
        for (final String[] chat : new String[][]{{"MessageListActivity.java", "search_view_messages",
                "activity_message_list.xml"}, {"GroupMessageListActivity.java", "group_search_view_messages",
                "activity_group_message_list.xml"}})
        {
            final String screen = ChatPinsTest.bare(ChatPinsTest.read(JAVA + chat[0]));
            assertTrue(chat[0], screen.contains("messageSearchView=ChatSearchField.bind(findViewById(R.id." + chat[1]
                                                + "));"));
            assertTrue(chat[0], screen.contains("messageSearchView.setOnQueryTextListener(newChatSearchField.QueryListener()"));
            assertFalse(chat[0], screen.contains("SearchView"
                                                 + ".OnQueryTextListener"));
            final String layout = ChatPinsTest.read("src/main/res/layout/" + chat[2]);
            final int at = layout.indexOf("android:id=\"@+id/" + chat[1] + "\"");
            assertTrue(chat[2], at > 0);
            final String include = layout.substring(layout.lastIndexOf("<", at), layout.indexOf("/>", at));
            assertTrue(chat[2], include.startsWith("<include"));
            assertTrue(chat[2], include.contains("layout=\"@layout/air_query_field\""));
            assertTrue(chat[2], include.contains("android:visibility=\"gone\""));
            assertFalse(chat[2], layout.contains("androidx.appcompat.widget.SearchView"));
        }
        final String field = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatSearchField.java"));
        assertTrue(field.contains("returnbind(root,R.drawable.kq_ic_x,R.string.air_search_close);"));
        assertTrue(field.contains("field.action(closeGlyph,closeLabel,()->search.setIconified(true));"));
        assertTrue(ChatPinsTest.read("src/main/res/values/strings_air.xml")
                               .contains("<string name=\"air_search_close\">Close</string>"));
    }
}
